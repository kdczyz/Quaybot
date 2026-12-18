package com.dsh.remote.device

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AlarmManager
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * 手机端非 Root 全部权限状态快照（供「设置 → 系统 → 权限设置」与本机 DSH 桥接查询）。
 */
data class DevicePermissionsSnapshot(
    val accessibilityEnabled: Boolean = false,
    val allFilesAccess: Boolean = false,
    val ignoreBatteryOptimizations: Boolean = false,
    val overlayAllowed: Boolean = false,
    val notificationListenerEnabled: Boolean = false,
    val usageStatsAllowed: Boolean = false,
    val writeSettingsAllowed: Boolean = false,
    val installPackagesAllowed: Boolean = false,
    val exactAlarmAllowed: Boolean = true,
    val postNotificationsAllowed: Boolean = true,
    // 常规运行时权限
    val cameraGranted: Boolean = false,
    val microphoneGranted: Boolean = false,
    val locationGranted: Boolean = false,
    val contactsGranted: Boolean = false,
    val calendarGranted: Boolean = false,
    val smsGranted: Boolean = false,
    val bluetoothGranted: Boolean = false,
    // 进阶：Shizuku / 开发者选项探测
    val shizukuInstalled: Boolean = false,
    val developerOptionsEnabled: Boolean = false,
) {
    /** 9 项核心非 Root 系统特权已授权数量。 */
    val coreGrantedCount: Int
        get() = listOf(
            accessibilityEnabled,
            allFilesAccess,
            ignoreBatteryOptimizations,
            overlayAllowed,
            notificationListenerEnabled,
            usageStatsAllowed,
            writeSettingsAllowed,
            installPackagesAllowed,
            exactAlarmAllowed,
        ).count { it }

    val coreTotalCount: Int get() = 9

    val runtimeGrantedCount: Int
        get() = listOf(
            cameraGranted,
            microphoneGranted,
            locationGranted,
            contactsGranted,
            calendarGranted,
            smsGranted,
            bluetoothGranted,
        ).count { it }

    val runtimeTotalCount: Int get() = 7

    val totalGrantedCount: Int get() = coreGrantedCount + runtimeGrantedCount
    val totalCount: Int get() = coreTotalCount + runtimeTotalCount
}

/**
 * 非 Root 最大权限集中检测与系统授权跳转中心。
 */
object DevicePermissionManager {

    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

    /** 返回当前系统版本可批量弹窗申请的常规运行时权限清单。 */
    fun runtimePermissionsForCurrentSdk(): Array<String> = buildList {
        add(Manifest.permission.CAMERA)
        add(Manifest.permission.RECORD_AUDIO)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(Manifest.permission.READ_CONTACTS)
        add(Manifest.permission.READ_CALENDAR)
        add(Manifest.permission.WRITE_CALENDAR)
        add(Manifest.permission.READ_SMS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.BLUETOOTH_SCAN)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
            add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
            add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }.toTypedArray()

    /** 实时读取当前所有非 Root 权限的授权状态。 */
    fun inspect(context: Context): DevicePermissionsSnapshot {
        val pm = context.packageManager
        val pkg = context.packageName
        return DevicePermissionsSnapshot(
            accessibilityEnabled = isAccessibilityEnabled(context),
            allFilesAccess = isAllFilesAccessGranted(context),
            ignoreBatteryOptimizations = isIgnoringBatteryOptimizations(context),
            overlayAllowed = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false),
            notificationListenerEnabled = isNotificationListenerEnabled(context),
            usageStatsAllowed = isUsageStatsGranted(context),
            writeSettingsAllowed = runCatching { Settings.System.canWrite(context) }.getOrDefault(false),
            installPackagesAllowed = runCatching { pm.canRequestPackageInstalls() }.getOrDefault(false),
            exactAlarmAllowed = isExactAlarmGranted(context),
            postNotificationsAllowed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                hasPerm(context, Manifest.permission.POST_NOTIFICATIONS)
            } else {
                NotificationManagerCompat.from(context).areNotificationsEnabled()
            },
            cameraGranted = hasPerm(context, Manifest.permission.CAMERA),
            microphoneGranted = hasPerm(context, Manifest.permission.RECORD_AUDIO),
            locationGranted = hasPerm(context, Manifest.permission.ACCESS_FINE_LOCATION) ||
                hasPerm(context, Manifest.permission.ACCESS_COARSE_LOCATION),
            contactsGranted = hasPerm(context, Manifest.permission.READ_CONTACTS),
            calendarGranted = hasPerm(context, Manifest.permission.READ_CALENDAR),
            smsGranted = hasPerm(context, Manifest.permission.READ_SMS),
            bluetoothGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                hasPerm(context, Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                true
            },
            shizukuInstalled = runCatching {
                pm.getPackageInfo(SHIZUKU_PACKAGE, 0)
                true
            }.getOrDefault(false),
            developerOptionsEnabled = runCatching {
                Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
            }.getOrDefault(false),
        )
    }

    fun isAccessibilityEnabled(context: Context): Boolean {
        if (QuayAccessibilityService.instance != null) return true
        val expected = ComponentName(context, QuayAccessibilityService::class.java).flattenToString()
        val expectedShort = ComponentName(context, QuayAccessibilityService::class.java).flattenToShortString()
        val enabledRaw = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull().orEmpty()
        if (enabledRaw.split(':').any { it.equals(expected, true) || it.equals(expectedShort, true) }) {
            return true
        }
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return false
        return runCatching {
            am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any { info ->
                info.resolveInfo?.serviceInfo?.let { si ->
                    si.packageName == context.packageName && si.name == QuayAccessibilityService::class.java.name
                } == true
            }
        }.getOrDefault(false)
    }

    fun isAllFilesAccessGranted(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        } else {
            hasPerm(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) &&
                hasPerm(context, Manifest.permission.READ_EXTERNAL_STORAGE)
        }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(false)
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        if (QuayNotificationListenerService.isConnected) return true
        return runCatching {
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        }.getOrDefault(false)
    }

    fun isUsageStatsGranted(context: Context): Boolean = runCatching {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    fun isExactAlarmGranted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return true
        return runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
    }

    private fun hasPerm(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    // ------------------------------------------------------------- 精准跳转各类系统授权页面

    fun openAccessibilitySettings(context: Context) {
        launchSettingsIntent(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    fun openAllFilesAccessSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val appIntent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            if (!launchSettingsIntent(context, appIntent)) {
                launchSettingsIntent(context, Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            openAppDetailsSettings(context)
        }
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        if (!launchSettingsIntent(context, direct)) {
            launchSettingsIntent(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    /**
     * 打开厂商自带的自启动 / 后台运行管理页。
     *
     * 不同 OEM（MIUI/HyperOS、EMUI/HarmonyOS、ColorOS、OriginOS、One UI 等）
     * 会在划掉最近任务卡片时绕过标准前台服务规则直接杀进程，
     * 必须引导用户把本应用加入自启动 / 后台白名单并锁定最近任务。
     * 厂商页面不存在时逐级回退到应用详情页。
     */
    fun openAutoStartSettings(context: Context) {
        val pkg = context.packageName
        val candidates = listOf(
            Intent().setComponent(
                ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ),
            Intent("miui.intent.action.OP_AUTO_START").apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                putExtra("package_name", pkg)
            },
            Intent().setComponent(
                ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ),
            Intent().setComponent(
                ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
            ),
            Intent().setComponent(
                ComponentName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ),
            Intent().setComponent(
                ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ),
            Intent().setComponent(
                ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
            ),
            Intent().setComponent(
                ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
            ),
            Intent().setComponent(
                ComponentName("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"),
            ),
            Intent().setComponent(
                ComponentName("com.iqoo.secure", "com.iqoo.secure.safeguard.PurviewTabActivity"),
            ),
            Intent().setComponent(
                ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            ),
            Intent().setComponent(
                ComponentName("com.samsung.android.lool", "com.samsung.android.lool.activity.BatteryActivity"),
            ),
            Intent().setComponent(
                ComponentName("com.meizu.safe", "com.meizu.safe.security.SecureAppActivity"),
            ),
        )
        for (intent in candidates) {
            if (launchSettingsIntent(context, intent)) return
        }
        openAppDetailsSettings(context)
    }

    fun openOverlaySettings(context: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        if (!launchSettingsIntent(context, intent)) openAppDetailsSettings(context)
    }

    fun openNotificationListenerSettings(context: Context) {
        launchSettingsIntent(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    fun openUsageAccessSettings(context: Context) {
        val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        if (!launchSettingsIntent(context, intent)) {
            launchSettingsIntent(context, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
    }

    fun openWriteSettings(context: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        if (!launchSettingsIntent(context, intent)) openAppDetailsSettings(context)
    }

    fun openInstallPackagesSettings(context: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        if (!launchSettingsIntent(context, intent)) openAppDetailsSettings(context)
    }

    fun openExactAlarmSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            if (!launchSettingsIntent(context, intent)) openAppDetailsSettings(context)
        } else {
            openAppDetailsSettings(context)
        }
    }

    fun openDeveloperOrWirelessDebuggingSettings(context: Context) {
        if (!launchSettingsIntent(context, Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))) {
            launchSettingsIntent(context, Intent(Settings.ACTION_SETTINGS))
        }
    }

    fun openShizukuOrGuide(context: Context): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
        if (launch != null) {
            return launchSettingsIntent(context, launch)
        }
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/zh-hans/"))
        return launchSettingsIntent(context, web)
    }

    fun openAppDetailsSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        launchSettingsIntent(context, intent)
    }

    private fun launchSettingsIntent(context: Context, intent: Intent): Boolean = runCatching {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}
