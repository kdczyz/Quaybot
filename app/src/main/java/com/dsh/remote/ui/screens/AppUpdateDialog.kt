package com.dsh.remote.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dsh.remote.download.DownloadFormat
import com.dsh.remote.ui.screens.chat.BorderLight
import com.dsh.remote.ui.screens.chat.ChipBg
import com.dsh.remote.ui.screens.chat.LinkBlue
import com.dsh.remote.ui.screens.chat.SurfaceWhite
import com.dsh.remote.ui.screens.chat.TextGray
import com.dsh.remote.ui.screens.chat.TextWhite
import com.dsh.remote.update.AppUpdateStatus
import com.dsh.remote.update.AppUpdateUiState
import com.dsh.remote.update.GitHubReleaseChecker

/**
 * 客户端应用更新提示弹窗：
 * - 展示新旧版本对比、发布日期、安装包体积与 GitHub Release 更新说明；
 * - 支持一键应用内下载（含大陆加速镜像自动回退 + 实时进度条）、下载中收起到后台通知栏、
 *   以及下载完成后一键调起系统安装器（含「安装未知应用」权限引导）；
 * - 也提供前往 GitHub 页面、稍后提醒与忽略此版本操作。
 */
@Composable
fun AppUpdateDialog(
    state: AppUpdateUiState,
    onDownloadOrInstall: () -> Unit,
    onCancelDownload: () -> Unit,
    onOpenGitHub: () -> Unit,
    onIgnoreVersion: () -> Unit,
    onDismiss: () -> Unit,
) {
    val release = state.latestRelease ?: return
    val isDownloading = state.status == AppUpdateStatus.DOWNLOADING
    val isReady = state.status == AppUpdateStatus.READY_TO_INSTALL && !state.downloadedApkPath.isNullOrBlank()
    val hasApk = release.apkAsset != null
    val publishedDate = GitHubReleaseChecker.formatPublishedDate(release.publishedAt)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = SurfaceWhite,
            border = BorderStroke(1.dp, BorderLight),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
            ) {
                // 顶部标题与关闭按钮
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(LinkBlue.copy(alpha = 0.12f)),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SystemUpdate,
                            contentDescription = null,
                            tint = LinkBlue,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "发现新版本",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextWhite,
                        )
                        Text(
                            text = release.title.ifBlank { "QuayBot v${release.versionName}" },
                            fontSize = 12.5.sp,
                            color = TextGray,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "关闭",
                            tint = TextGray,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                // 版本对比与安装包元信息胶囊
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = ChipBg,
                        border = BorderStroke(1.dp, BorderLight),
                    ) {
                        Text(
                            text = "v${state.currentVersion.trimStart('v', 'V')}",
                            fontSize = 12.sp,
                            color = TextGray,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                    Text("→", fontSize = 13.sp, color = TextGray)
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = LinkBlue.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, LinkBlue.copy(alpha = 0.35f)),
                    ) {
                        Text(
                            text = "v${release.versionName}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = LinkBlue,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (publishedDate.isNotBlank()) {
                        Text(
                            text = publishedDate,
                            fontSize = 11.5.sp,
                            color = TextGray,
                        )
                    }
                }

                if (release.apkAsset != null) {
                    Spacer(Modifier.height(8.dp))
                    val sizeText = if (release.apkAsset.sizeBytes > 0L) {
                        " · ${DownloadFormat.formatBytes(release.apkAsset.sizeBytes)}"
                    } else {
                        ""
                    }
                    Text(
                        text = "安装包：${release.apkAsset.name}$sizeText",
                        fontSize = 12.sp,
                        color = TextGray,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(Modifier.height(12.dp))

                // 更新日志区域
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ChipBg,
                    border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp, max = 220.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                    ) {
                        Text(
                            text = "更新内容",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextGray,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = release.releaseNotes.ifBlank {
                                "GitHub 已发布 QuayBot v${release.versionName} 新版本安装包，建议更新以获取最新功能与问题修复。"
                            },
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = TextWhite,
                        )
                    }
                }

                // 下载进度区
                if (isDownloading) {
                    Spacer(Modifier.height(14.dp))
                    val indeterminate = state.totalBytes <= 0L
                    if (indeterminate) {
                        LinearProgressIndicator(
                            color = LinkBlue,
                            trackColor = BorderLight,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { (state.downloadProgress / 100f).coerceIn(0f, 1f) },
                            color = LinkBlue,
                            trackColor = BorderLight,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        val progressDesc = buildString {
                            if (!indeterminate) append("${state.downloadProgress}% · ")
                            append(DownloadFormat.sizeProgressText(state.downloadedBytes, state.totalBytes))
                            if (state.downloadSourceLabel.isNotBlank()) {
                                append(" · ${state.downloadSourceLabel}")
                            }
                        }
                        Text(
                            text = progressDesc,
                            fontSize = 12.sp,
                            color = TextGray,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "取消",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFFDC2626),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = onCancelDownload)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                } else if (isReady) {
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF16A34A).copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, Color(0xFF16A34A).copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "安装包已下载完成，点击下方按钮立即调起系统安装器。",
                            fontSize = 12.5.sp,
                            color = Color(0xFF16A34A),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }

                // 错误或权限提示
                state.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                    Spacer(Modifier.height(10.dp))
                    val warnColor = if (state.needsUnknownSourcePermission) Color(0xFFD97706) else Color(0xFFDC2626)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = warnColor.copy(alpha = 0.10f),
                        border = BorderStroke(1.dp, warnColor.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = err,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = warnColor,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                // 主行动按钮
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    OutlinedButton(
                        onClick = onOpenGitHub,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, BorderLight),
                        modifier = Modifier.weight(0.9f),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = TextWhite,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "GitHub",
                            fontSize = 13.5.sp,
                            color = TextWhite,
                            maxLines = 1,
                        )
                    }

                    Button(
                        onClick = if (isDownloading) onDismiss else onDownloadOrInstall,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = LinkBlue,
                            contentColor = Color.White,
                        ),
                        modifier = Modifier.weight(1.3f),
                    ) {
                        Icon(
                            imageVector = if (isReady) Icons.Filled.SystemUpdate else Icons.Filled.Download,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = when {
                                isDownloading -> "后台下载"
                                isReady -> "立即安装"
                                hasApk -> "立即更新"
                                else -> "前往下载"
                            },
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }

                if (!isDownloading) {
                    Spacer(Modifier.height(6.dp))
                    HorizontalDivider(color = BorderLight.copy(alpha = 0.5f))
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp),
                    ) {
                        TextButton(onClick = onIgnoreVersion) {
                            Text("忽略此版本", fontSize = 12.5.sp, color = TextGray)
                        }
                        TextButton(onClick = onDismiss) {
                            Text("稍后提醒", fontSize = 12.5.sp, color = TextGray)
                        }
                    }
                }
            }
        }
    }
}
