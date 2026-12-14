package com.dsh.remote.ui.screens.chat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeveloperMode
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SettingsApplications
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.dsh.remote.device.AndroidMcpHandler
import com.dsh.remote.device.DeviceControlOverlay
import com.dsh.remote.device.DevicePermissionManager
import com.dsh.remote.device.DevicePermissionsSnapshot
import com.dsh.remote.device.LocalDeviceBridge

/**
 * 记住并随页面 ON_RESUME 自动刷新的手机非 Root 权限快照。
 */
@Composable
internal fun rememberDevicePermissionsSnapshot(): Pair<DevicePermissionsSnapshot, () -> Unit> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var snapshot by remember { mutableStateOf(DevicePermissionManager.inspect(context)) }
    val refresh: () -> Unit = remember(context) {
        { snapshot = DevicePermissionManager.inspect(context) }
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                snapshot = DevicePermissionManager.inspect(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return snapshot to refresh
}

/**
 * 「设置 → 系统 → 权限设置」二级页内容：
 * 内置本机 DSH 省电模式开关 + Android 非 Root 全部核心权限与运行时权限一站式授权中心。
 */
@OptIn(ExperimentalLayoutApi::class)
internal fun LazyListScope.devicePermissionsSettingsItems(
    snapshot: DevicePermissionsSnapshot,
    onRefresh: () -> Unit,
    localDshPowerSave: Boolean,
    onToggleLocalDshPowerSave: (Boolean) -> Unit,
) {
    // 顶部总览卡片 + 紧急接管恢复横幅
    item(key = "dev-perm-summary") {
        val green = Color(0xFF10B981)
        val red = Color(0xFFEF4444)
        val emergencyStopped by DeviceControlOverlay.emergencyStopped.collectAsState()
        val mcpRunning = LocalDeviceBridge.isRunning()
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (emergencyStopped) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = red.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, red.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "AI 控机已紧急暂停（人工接管中）",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = red,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "所有点击、滑动、输入与打开应用工具均已被拦截，点击右侧按钮后方可恢复。",
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = TextGray,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Button(
                            onClick = { DeviceControlOverlay.resumeControl() },
                            colors = ButtonDefaults.buttonColors(containerColor = green),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text("恢复控制", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SurfaceWhite,
                border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(16.dp),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(green.copy(alpha = 0.14f)),
                    ) {
                        Icon(Icons.Filled.Security, contentDescription = null, tint = green, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "非 Root 手机最大权限中心",
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextWhite,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "已授权 ${snapshot.totalGrantedCount} / ${snapshot.totalCount} 项 · Android MCP（${AndroidMcpHandler.ALL_TOOL_NAMES.size} 工具）${if (mcpRunning) "运行中" else "随本机 DSH 自动启动"}",
                            fontSize = 12.sp,
                            color = TextGray,
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = ChipBg,
                        border = BorderStroke(1.dp, BorderLight),
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onRefresh),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Refresh, contentDescription = "刷新状态", tint = TextGray, modifier = Modifier.size(17.dp))
                        }
                    }
                }
            }
        }
    }

    // 分组 1：省电模式与后台保活
    item(key = "dev-perm-power") {
        val context = LocalContext.current
        Column {
            Text(
                "省电与后台运行",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = TextGray,
                modifier = Modifier.padding(start = 6.dp, bottom = 6.dp),
            )
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SurfaceWhite,
                border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleLocalDshPowerSave(!localDshPowerSave) },
                    ) {
                        PermissionIconBadge(
                            icon = Icons.Filled.BatterySaver,
                            tint = Color(0xFF10B981),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("省电模式", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = TextWhite)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (localDshPowerSave) {
                                    "已开启 · 切后台继续保活，划掉 App 卡片或退出时自动优雅停止本机 DSH 及 PRoot/Node 子进程"
                                } else {
                                    "默认关闭 · 平时退出 App 或划掉后台卡片不会停止本机 DSH 运行"
                                },
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = TextGray,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = localDshPowerSave,
                            onCheckedChange = onToggleLocalDshPowerSave,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = LinkBlue,
                            ),
                        )
                    }

                    HorizontalDivider(Modifier.padding(vertical = 12.dp), color = BorderLight.copy(alpha = 0.6f))

                    PermissionActionRow(
                        icon = Icons.Filled.BatterySaver,
                        iconTint = Color(0xFFF59E0B),
                        title = "忽略电池优化（后台白名单）",
                        subtitle = "防止系统 Doze 省电机制冻结本机 DSH 进程与定时任务",
                        granted = snapshot.ignoreBatteryOptimizations,
                        actionLabel = if (snapshot.ignoreBatteryOptimizations) "已放行" else "去开启",
                        onClick = { DevicePermissionManager.openBatteryOptimizationSettings(context) },
                    )
                }
            }
        }
    }

    // 分组 2：非 Root 核心控制权限
    item(key = "dev-perm-core") {
        val context = LocalContext.current
        Column {
            Text(
                "核心系统特权（非 Root 最高能力）",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = TextGray,
                modifier = Modifier.padding(start = 6.dp, bottom = 6.dp),
            )
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SurfaceWhite,
                border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    PermissionActionRow(
                        icon = Icons.Filled.AccessibilityNew,
                        iconTint = LinkBlue,
                        title = "无障碍控制手机（推荐优先开启）",
                        subtitle = "读取当前屏幕控件树并执行点击、滑动、输入与截屏，已直连本机 DSH 本地设备桥接",
                        granted = snapshot.accessibilityEnabled,
                        actionLabel = if (snapshot.accessibilityEnabled) "已开启" else "去开启",
                        onClick = { DevicePermissionManager.openAccessibilitySettings(context) },
                    )
                    HorizontalDivider(Modifier.padding(vertical = 11.dp), color = BorderLight.copy(alpha = 0.6f))
                    PermissionActionRow(
                        icon = Icons.Filled.FolderOpen,
                        iconTint = Color(0xFF10B981),
                        title = "所有文件访问（/sdcard 后端直连）",
                        subtitle = "授权后本机 DSH 可通过 MCP 工具直接读写相册、下载与文档，无需点屏，并自动挂载到容器 /sdcard",
                        granted = snapshot.allFilesAccess,
                        actionLabel = if (snapshot.allFilesAccess) "已授权" else "去授权",
                        onClick = { DevicePermissionManager.openAllFilesAccessSettings(context) },
                    )
                    HorizontalDivider(Modifier.padding(vertical = 11.dp), color = BorderLight.copy(alpha = 0.6f))
                    PermissionActionRow(
                        icon = Icons.Filled.Layers,
                        iconTint = Color(0xFF8B5CF6),
                        title = "悬浮窗权限",
                        subtitle = "允许在其他应用上层显示执行状态、急停或人工接管面板，并辅助后台拉起",
                        granted = snapshot.overlayAllowed,
                        actionLabel = if (snapshot.overlayAllowed) "已授权" else "去开启",
                        onClick = { DevicePermissionManager.openOverlaySettings(context) },
                    )
                    HorizontalDivider(Modifier.padding(vertical = 11.dp), color = BorderLight.copy(alpha = 0.6f))
                    PermissionActionRow(
                        icon = Icons.Filled.NotificationsActive,
                        iconTint = Color(0xFFF59E0B),
                        title = "通知读取服务（后端直连）",
                        subtitle = "免下拉通知栏，通过 MCP 直接读取验证码、聊天与日程通知摘要",
                        granted = snapshot.notificationListenerEnabled,
                        actionLabel = if (snapshot.notificationListenerEnabled) "已开启" else "去开启",
                        onClick = { DevicePermissionManager.openNotificationListenerSettings(context) },
                    )
                    HorizontalDivider(Modifier.padding(vertical = 11.dp), color = BorderLight.copy(alpha = 0.6f))
                    PermissionActionRow(
                        icon = Icons.Filled.Apps,
                        iconTint = LinkBlue,
                        title = "应用使用情况统计（后端直连）",
                        subtitle = "通过 MCP 直接查询各应用今日/近期使用时长与最近打开记录，无需翻看系统统计页",
                        granted = snapshot.usageStatsAllowed,
                        actionLabel = if (snapshot.usageStatsAllowed) "已授权" else "去开启",
                        onClick = { DevicePermissionManager.openUsageAccessSettings(context) },
                    )
                    HorizontalDivider(Modifier.padding(vertical = 11.dp), color = BorderLight.copy(alpha = 0.6f))
                    PermissionActionRow(
                        icon = Icons.Filled.Tune,
                        iconTint = Color(0xFF06B6D4),
                        title = "修改系统设置（后端直连）",
                        subtitle = "通过 MCP 直接秒改屏幕亮度、自动亮度、自动旋转、息屏时长与音量/响铃模式，无需点开设置页",
                        granted = snapshot.writeSettingsAllowed,
                        actionLabel = if (snapshot.writeSettingsAllowed) "已授权" else "去开启",
                        onClick = { DevicePermissionManager.openWriteSettings(context) },
                    )
                    HorizontalDivider(Modifier.padding(vertical = 11.dp), color = BorderLight.copy(alpha = 0.6f))
                    PermissionActionRow(
                        icon = Icons.Filled.SystemUpdateAlt,
                        iconTint = Color(0xFFEC4899),
                        title = "安装未知来源应用",
                        subtitle = "允许直接调起系统软件包安装器安装下载或生成的 APK",
                        granted = snapshot.installPackagesAllowed,
                        actionLabel = if (snapshot.installPackagesAllowed) "已授权" else "去开启",
                        onClick = { DevicePermissionManager.openInstallPackagesSettings(context) },
                    )
                    HorizontalDivider(Modifier.padding(vertical = 11.dp), color = BorderLight.copy(alpha = 0.6f))
                    PermissionActionRow(
                        icon = Icons.Filled.Alarm,
                        iconTint = Color(0xFF10B981),
                        title = "精确闹钟与定时触发",
                        subtitle = "保证本机 DSH 的定时任务与例程在息屏休眠时准时唤醒执行",
                        granted = snapshot.exactAlarmAllowed,
                        actionLabel = if (snapshot.exactAlarmAllowed) "已授权" else "去开启",
                        onClick = { DevicePermissionManager.openExactAlarmSettings(context) },
                    )
                }
            }
        }
    }

    // 分组 3：常规硬件与个人数据权限（支持一键批量申请）
    item(key = "dev-perm-runtime") {
        val context = LocalContext.current
        val runtimeLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions(),
        ) {
            onRefresh()
        }
        Column {
            Text(
                "硬件与个人数据权限（${snapshot.runtimeGrantedCount}/${snapshot.runtimeTotalCount} 已授权）",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = TextGray,
                modifier = Modifier.padding(start = 6.dp, bottom = 6.dp),
            )
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SurfaceWhite,
                border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        "包含相机、麦克风、定位、通讯录、日历、短信与蓝牙/附近设备，可一键依次弹窗授予；若曾点过「不再询问」，请点下方打开系统应用权限页手动开启。",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = TextGray,
                    )
                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RuntimePermChip("相机", snapshot.cameraGranted)
                        RuntimePermChip("麦克风", snapshot.microphoneGranted)
                        RuntimePermChip("精确定位", snapshot.locationGranted)
                        RuntimePermChip("通讯录", snapshot.contactsGranted)
                        RuntimePermChip("日历", snapshot.calendarGranted)
                        RuntimePermChip("短信", snapshot.smsGranted)
                        RuntimePermChip("蓝牙 / 附近设备", snapshot.bluetoothGranted)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                runtimeLauncher.launch(DevicePermissionManager.runtimePermissionsForCurrentSdk())
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = LinkBlue),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1.3f).height(42.dp),
                        ) {
                            Text("一键申请全部常用权限", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = { DevicePermissionManager.openAppDetailsSettings(context) },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, BorderLight),
                            modifier = Modifier.weight(0.9f).height(42.dp),
                        ) {
                            Icon(Icons.Filled.SettingsApplications, contentDescription = null, tint = TextGray, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("系统详情", color = TextWhite, fontSize = 12.5.sp)
                        }
                    }
                }
            }
        }
    }

    // 分组 4：进阶无线调试 / Shizuku（非 Root 权限天花板）
    item(key = "dev-perm-shizuku") {
        val context = LocalContext.current
        Column {
            Text(
                "进阶：无线调试 / Shizuku（非 Root 权限上限）",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = TextGray,
                modifier = Modifier.padding(start = 6.dp, bottom = 6.dp),
            )
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = SurfaceWhite,
                border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PermissionIconBadge(icon = Icons.Filled.DeveloperMode, tint = Color(0xFF6366F1))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (snapshot.shizukuInstalled) "已检测到 Shizuku（可通过无线调试提权）" else "搭配无线调试 + Shizuku 获取 Shell 级权限",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextWhite,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "Android 11+ 免电脑开启「无线调试」并配合 Shizuku，可在非 Root 状态下获得 ADB shell（UID 2000）权限，解锁静默装卸 APK、读写 Android/data、dumpsys 与后台虚拟副屏操作。",
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = TextGray,
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { DevicePermissionManager.openShizukuOrGuide(context) },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, LinkBlue.copy(alpha = 0.5f)),
                            modifier = Modifier.weight(1f).height(40.dp),
                        ) {
                            Text(
                                if (snapshot.shizukuInstalled) "打开 Shizuku" else "Shizuku 官网",
                                color = LinkBlue,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        OutlinedButton(
                            onClick = { DevicePermissionManager.openDeveloperOrWirelessDebuggingSettings(context) },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, BorderLight),
                            modifier = Modifier.weight(1f).height(40.dp),
                        ) {
                            Text(
                                if (snapshot.developerOptionsEnabled) "打开开发者选项" else "系统设置 / 开发者",
                                color = TextWhite,
                                fontSize = 12.5.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionIconBadge(icon: ImageVector, tint: Color) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(tint.copy(alpha = 0.14f)),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun PermissionActionRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    onClick: () -> Unit,
) {
    val green = Color(0xFF10B981)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        PermissionIconBadge(icon = icon, tint = iconTint)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextWhite)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, fontSize = 11.5.sp, lineHeight = 16.sp, color = TextGray)
        }
        Spacer(Modifier.width(8.dp))
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = if (granted) green.copy(alpha = 0.14f) else LinkBlue.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, if (granted) green.copy(alpha = 0.4f) else LinkBlue.copy(alpha = 0.45f)),
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .clickable(onClick = onClick),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                if (granted) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = green, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = actionLabel,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (granted) green else LinkBlue,
                )
            }
        }
    }
}

@Composable
private fun RuntimePermChip(label: String, granted: Boolean) {
    val green = Color(0xFF10B981)
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (granted) green.copy(alpha = 0.13f) else ChipBg,
        border = BorderStroke(1.dp, if (granted) green.copy(alpha = 0.4f) else BorderLight),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        ) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(if (granted) green else TextGray.copy(alpha = 0.6f)),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                fontSize = 11.5.sp,
                fontWeight = if (granted) FontWeight.SemiBold else FontWeight.Normal,
                color = if (granted) green else TextGray,
            )
        }
    }
}
