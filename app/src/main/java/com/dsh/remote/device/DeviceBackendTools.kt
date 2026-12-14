package com.dsh.remote.device

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.usage.UsageStatsManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import android.provider.Telephony
import androidx.core.content.ContextCompat
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * Android 非 Root 后端直连系统 API 工具实现（免无障碍、免识图、毫秒级执行）。
 *
 * 覆盖：
 * - 闹钟与倒计时（[AlarmClock]）
 * - 系统设置与音量控制（[Settings.System] + [AudioManager]）
 * - 手机共享存储 `/sdcard` 文件管理（[Environment.getExternalStorageDirectory] + 路径防穿越校验）
 * - 应用使用情况统计（[UsageStatsManager]）与设备硬件状态（电量/网络/内存/存储）
 * - 个人数据直连（通讯录、日历读写、短信查询、定位读取，严格校验对应运行时权限）
 */
object DeviceBackendTools {

    data class BackendResult(
        val ok: Boolean,
        val payload: JsonObject,
        val error: String? = null,
    )

    private const val MAX_STORAGE_READ_FILE_BYTES = 5L * 1024 * 1024 // 5 MB

    // ------------------------------------------------------------- 1) 闹钟与倒计时

    /**
     * 通过系统 [AlarmClock.ACTION_SET_ALARM] 直接设置闹钟（已声明 `SET_ALARM` 权限，支持静默创建）。
     */
    fun setAlarm(
        context: Context,
        hour: Int,
        minute: Int,
        message: String = "",
        days: List<String> = emptyList(),
        skipUi: Boolean = true,
    ): BackendResult {
        if (hour !in 0..23 || minute !in 0..59) {
            return err("无效时间：hour 需在 0-23，minute 需在 0-59（收到 $hour:$minute）")
        }
        val calendarDays = parseAlarmDays(days)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            if (message.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, message.trim())
            if (calendarDays.isNotEmpty()) putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, ArrayList(calendarDays))
            putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            ok(
                buildJsonObject {
                    put("ok", true)
                    put("hour", hour)
                    put("minute", minute)
                    put("time", "%02d:%02d".format(Locale.US, hour, minute))
                    if (message.isNotBlank()) put("message", message.trim())
                    put("skipUi", skipUi)
                    if (days.isNotEmpty()) {
                        put("days", buildJsonArray { days.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
                    }
                },
            )
        }.getOrElse { e ->
            err("设置系统闹钟失败（设备可能未安装兼容时钟应用）: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** 通过系统 [AlarmClock.ACTION_SET_TIMER] 直接启动倒计时。 */
    fun setTimer(
        context: Context,
        seconds: Int,
        message: String = "",
        skipUi: Boolean = true,
    ): BackendResult {
        if (seconds !in 1..86_400) {
            return err("倒计时秒数需在 1–86400 之间（收到 $seconds）")
        }
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            if (message.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, message.trim())
            putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            ok(
                buildJsonObject {
                    put("ok", true)
                    put("seconds", seconds)
                    if (message.isNotBlank()) put("message", message.trim())
                    put("skipUi", skipUi)
                },
            )
        }.getOrElse { e ->
            err("启动倒计时失败: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    // ------------------------------------------------------------- 2) 系统设置与音量

    /** 读取亮度、自动亮度、自动旋转、息屏时长与各类音量/响铃模式。 */
    fun getSystemSettings(context: Context): BackendResult {
        val cr = context.contentResolver
        val brightness = runCatching {
            Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrDefault(-1)
        val brightnessMode = runCatching {
            Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE)
        }.getOrDefault(-1)
        val autoRotate = runCatching {
            Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION) == 1
        }.getOrDefault(false)
        val screenTimeoutMs = runCatching {
            Settings.System.getInt(cr, Settings.System.SCREEN_OFF_TIMEOUT)
        }.getOrDefault(-1)
        val canWrite = runCatching { Settings.System.canWrite(context) }.getOrDefault(false)

        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val ringerMode = when (am?.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "silent"
            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            AudioManager.RINGER_MODE_NORMAL -> "normal"
            else -> "unknown"
        }

        fun streamObj(stream: Int): JsonObject {
            val cur = am?.getStreamVolume(stream) ?: 0
            val max = (am?.getStreamMaxVolume(stream) ?: 1).coerceAtLeast(1)
            val pct = ((cur.toFloat() / max.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
            return buildJsonObject {
                put("current", cur)
                put("max", max)
                put("percent", pct)
            }
        }

        return ok(
            buildJsonObject {
                put("ok", true)
                put("writeSettingsAllowed", canWrite)
                if (brightness >= 0) {
                    put("brightness", brightness)
                    put("brightnessPercent", brightnessToPercent(brightness))
                }
                put("autoBrightness", brightnessMode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
                put("autoRotate", autoRotate)
                if (screenTimeoutMs >= 0) {
                    put("screenTimeoutMs", screenTimeoutMs)
                    put("screenTimeoutSeconds", screenTimeoutMs / 1000)
                }
                put("ringerMode", ringerMode)
                if (am != null) {
                    put("volumes", buildJsonObject {
                        put("media", streamObj(AudioManager.STREAM_MUSIC))
                        put("ring", streamObj(AudioManager.STREAM_RING))
                        put("alarm", streamObj(AudioManager.STREAM_ALARM))
                        put("notification", streamObj(AudioManager.STREAM_NOTIFICATION))
                    })
                }
            },
        )
    }

    /** 后端直接修改亮度、自动亮度、自动旋转、息屏时长、音量与响铃模式。 */
    fun setSystemSettings(
        context: Context,
        brightnessPercent: Int? = null,
        autoBrightness: Boolean? = null,
        autoRotate: Boolean? = null,
        screenTimeoutSeconds: Int? = null,
        mediaVolumePercent: Int? = null,
        alarmVolumePercent: Int? = null,
        ringVolumePercent: Int? = null,
        notificationVolumePercent: Int? = null,
        ringerMode: String? = null,
    ): BackendResult {
        val wantsWriteSettings = brightnessPercent != null ||
            autoBrightness != null ||
            autoRotate != null ||
            screenTimeoutSeconds != null
        val canWrite = runCatching { Settings.System.canWrite(context) }.getOrDefault(false)
        if (wantsWriteSettings && !canWrite) {
            return err("未授予「修改系统设置」权限，请先在 QuayBot「设置 → 系统 → 权限设置」中开启「修改系统设置」。")
        }

        val applied = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val cr = context.contentResolver

        if (autoBrightness != null) {
            val mode = if (autoBrightness) {
                Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            } else {
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            }
            if (runCatching { Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, mode) }.getOrDefault(false)) {
                applied += "autoBrightness=$autoBrightness"
            } else {
                warnings += "设置自动亮度失败"
            }
        }
        if (brightnessPercent != null) {
            val b = percentToBrightness(brightnessPercent)
            // 设置手动亮度时若未显式开启自动亮度，先切到手动模式使亮度立即生效
            if (autoBrightness != true) {
                runCatching {
                    Settings.System.putInt(
                        cr,
                        Settings.System.SCREEN_BRIGHTNESS_MODE,
                        Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
                    )
                }
            }
            if (runCatching { Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, b) }.getOrDefault(false)) {
                applied += "brightnessPercent=${brightnessPercent.coerceIn(0, 100)}($b/255)"
            } else {
                warnings += "设置屏幕亮度失败"
            }
        }
        if (autoRotate != null) {
            val v = if (autoRotate) 1 else 0
            if (runCatching { Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, v) }.getOrDefault(false)) {
                applied += "autoRotate=$autoRotate"
            } else {
                warnings += "设置自动旋转失败"
            }
        }
        if (screenTimeoutSeconds != null) {
            val ms = screenTimeoutSeconds.coerceIn(15, 1800) * 1000
            if (runCatching { Settings.System.putInt(cr, Settings.System.SCREEN_OFF_TIMEOUT, ms) }.getOrDefault(false)) {
                applied += "screenTimeoutSeconds=${ms / 1000}"
            } else {
                warnings += "设置息屏时长失败"
            }
        }

        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        fun setStreamPercent(name: String, stream: Int, pct: Int?) {
            if (pct == null) return
            if (am == null) {
                warnings += "AudioManager 不可用"
                return
            }
            val bounded = pct.coerceIn(0, 100)
            val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
            val target = ((bounded / 100f) * max).roundToInt().coerceIn(0, max)
            runCatching {
                am.setStreamVolume(stream, target, 0)
                applied += "$name=$bounded%($target/$max)"
            }.onFailure { e ->
                warnings += "设置 $name 失败: ${e.message ?: e.javaClass.simpleName}"
            }
        }

        setStreamPercent("mediaVolume", AudioManager.STREAM_MUSIC, mediaVolumePercent)
        setStreamPercent("alarmVolume", AudioManager.STREAM_ALARM, alarmVolumePercent)
        setStreamPercent("ringVolume", AudioManager.STREAM_RING, ringVolumePercent)
        setStreamPercent("notificationVolume", AudioManager.STREAM_NOTIFICATION, notificationVolumePercent)

        if (!ringerMode.isNullOrBlank()) {
            if (am == null) {
                warnings += "AudioManager 不可用"
            } else {
                val targetMode = when (ringerMode.trim().lowercase()) {
                    "normal" -> AudioManager.RINGER_MODE_NORMAL
                    "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
                    "silent" -> AudioManager.RINGER_MODE_SILENT
                    else -> null
                }
                if (targetMode == null) {
                    warnings += "不支持的 ringerMode: $ringerMode（支持 normal/vibrate/silent）"
                } else {
                    runCatching {
                        am.ringerMode = targetMode
                        applied += "ringerMode=${ringerMode.trim().lowercase()}"
                    }.onFailure { e ->
                        warnings += "切换响铃模式失败（系统勿扰策略限制）: ${e.message ?: e.javaClass.simpleName}"
                    }
                }
            }
        }

        if (applied.isEmpty() && warnings.isEmpty()) {
            return err("请至少提供一个要修改的设置项（brightnessPercent/autoBrightness/autoRotate/screenTimeoutSeconds/音量/ringerMode）")
        }

        val success = applied.isNotEmpty()
        return BackendResult(
            ok = success,
            payload = buildJsonObject {
                put("ok", success)
                put("applied", buildJsonArray { applied.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
                if (warnings.isNotEmpty()) {
                    put("warnings", buildJsonArray { warnings.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
                }
            },
            error = if (success) null else warnings.joinToString("; "),
        )
    }

    // ------------------------------------------------------------- 3) 手机全盘文件管理 (/sdcard)

    private fun sdcardRoot(): File = runCatching {
        Environment.getExternalStorageDirectory()
    }.getOrDefault(File("/storage/emulated/0"))

    fun storageList(context: Context, rawPath: String = "", query: String = "", limit: Int = 100): BackendResult {
        if (!DevicePermissionManager.isAllFilesAccessGranted(context)) {
            return err("未授予「所有文件访问」权限，请先在 QuayBot「设置 → 系统 → 权限设置」中开启。")
        }
        val root = sdcardRoot()
        val target = resolveSdcardPath(root, rawPath)
            ?: return err("路径非法或越界（仅允许访问手机共享存储 /sdcard 内部路径）: $rawPath")
        if (!target.exists()) return err("目录不存在: ${toVirtualSdcardPath(root, target)}")
        if (!target.isDirectory) return err("目标不是文件夹: ${toVirtualSdcardPath(root, target)}")

        val q = query.trim().lowercase()
        val children = target.listFiles().orEmpty()
            .filter { q.isEmpty() || it.name.lowercase().contains(q) }
            .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
        val bounded = limit.coerceIn(1, 300)
        val sliced = children.take(bounded)
        return ok(
            buildJsonObject {
                put("ok", true)
                put("path", toVirtualSdcardPath(root, target))
                put("totalCount", children.size)
                put("truncated", children.size > sliced.size)
                put("entries", buildJsonArray {
                    for (f in sliced) {
                        add(buildJsonObject {
                            put("name", f.name)
                            put("path", toVirtualSdcardPath(root, f))
                            put("isDirectory", f.isDirectory)
                            put("sizeBytes", if (f.isFile) f.length() else 0L)
                            put("lastModified", f.lastModified())
                        })
                    }
                })
            },
        )
    }

    fun storageRead(context: Context, rawPath: String, maxChars: Int = 24_000): BackendResult {
        if (!DevicePermissionManager.isAllFilesAccessGranted(context)) {
            return err("未授予「所有文件访问」权限，请先在 QuayBot「设置 → 系统 → 权限设置」中开启。")
        }
        val root = sdcardRoot()
        val target = resolveSdcardPath(root, rawPath)
            ?: return err("路径非法或越界: $rawPath")
        if (!target.isFile) return err("文件不存在或不是普通文件: ${toVirtualSdcardPath(root, target)}")
        val size = target.length()
        if (size > MAX_STORAGE_READ_FILE_BYTES) {
            return err("文件过大（${size / 1024} KB > 5120 KB），请避免直接整文件读入上下文")
        }
        return runCatching {
            val limit = maxChars.coerceIn(256, 80_000)
            val fullText = target.readText(Charsets.UTF_8)
            val truncated = fullText.length > limit
            val text = if (truncated) fullText.take(limit) else fullText
            ok(
                buildJsonObject {
                    put("ok", true)
                    put("path", toVirtualSdcardPath(root, target))
                    put("sizeBytes", size)
                    put("truncated", truncated)
                    put("content", text)
                },
            )
        }.getOrElse { e ->
            err("读取文件失败: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun storageWrite(context: Context, rawPath: String, content: String, append: Boolean = false): BackendResult {
        if (!DevicePermissionManager.isAllFilesAccessGranted(context)) {
            return err("未授予「所有文件访问」权限，请先在 QuayBot「设置 → 系统 → 权限设置」中开启。")
        }
        val root = sdcardRoot()
        val target = resolveSdcardPath(root, rawPath)
            ?: return err("路径非法或越界: $rawPath")
        if (target.canonicalFile == root.canonicalFile) {
            return err("不能直接覆写 /sdcard 根目录，请指定具体文件路径")
        }
        return runCatching {
            target.parentFile?.mkdirs()
            if (append) {
                target.appendText(content, Charsets.UTF_8)
            } else {
                target.writeText(content, Charsets.UTF_8)
            }
            ok(
                buildJsonObject {
                    put("ok", true)
                    put("path", toVirtualSdcardPath(root, target))
                    put("append", append)
                    put("bytesWritten", content.toByteArray(Charsets.UTF_8).size)
                    put("totalSizeBytes", target.length())
                },
            )
        }.getOrElse { e ->
            err("写入文件失败: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun storageMkdir(context: Context, rawPath: String): BackendResult {
        if (!DevicePermissionManager.isAllFilesAccessGranted(context)) {
            return err("未授予「所有文件访问」权限，请先在 QuayBot「设置 → 系统 → 权限设置」中开启。")
        }
        val root = sdcardRoot()
        val target = resolveSdcardPath(root, rawPath)
            ?: return err("路径非法或越界: $rawPath")
        return runCatching {
            val existed = target.isDirectory
            val created = existed || target.mkdirs()
            if (!created) return@runCatching err("创建文件夹失败: ${toVirtualSdcardPath(root, target)}")
            ok(
                buildJsonObject {
                    put("ok", true)
                    put("path", toVirtualSdcardPath(root, target))
                    put("alreadyExisted", existed)
                },
            )
        }.getOrElse { e ->
            err("创建文件夹失败: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun storageDelete(context: Context, rawPath: String, recursive: Boolean = false): BackendResult {
        if (!DevicePermissionManager.isAllFilesAccessGranted(context)) {
            return err("未授予「所有文件访问」权限，请先在 QuayBot「设置 → 系统 → 权限设置」中开启。")
        }
        val root = sdcardRoot()
        val target = resolveSdcardPath(root, rawPath)
            ?: return err("路径非法或越界: $rawPath")
        if (target.canonicalFile == root.canonicalFile) {
            return err("出于安全保护，禁止删除 /sdcard 根目录")
        }
        if (!target.exists()) return err("目标不存在: ${toVirtualSdcardPath(root, target)}")
        if (target.isDirectory && !recursive && target.listFiles().orEmpty().isNotEmpty()) {
            return err("目标文件夹非空；如确认整目录删除请传 recursive=true")
        }
        return runCatching {
            val deleted = if (target.isDirectory && recursive) target.deleteRecursively() else target.delete()
            if (!deleted) return@runCatching err("删除失败: ${toVirtualSdcardPath(root, target)}")
            ok(
                buildJsonObject {
                    put("ok", true)
                    put("path", toVirtualSdcardPath(root, target))
                    put("deleted", true)
                },
            )
        }.getOrElse { e ->
            err("删除失败: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    // ------------------------------------------------------------- 4) 应用使用情况 & 设备硬件信息

    fun getAppUsageStats(context: Context, hours: Int = 24, limit: Int = 25): BackendResult {
        if (!DevicePermissionManager.isUsageStatsGranted(context)) {
            return err("未授予「应用使用情况统计」权限，请先在 QuayBot「设置 → 系统 → 权限设置」中开启。")
        }
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return err("UsageStatsManager 不可用")
        val boundedHours = hours.coerceIn(1, 168)
        val endMs = System.currentTimeMillis()
        val startMs = endMs - boundedHours * 3_600_000L
        val raw = usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST, startMs, endMs).orEmpty()

        // 同一包名可能跨多个分桶，合并前景时长并取最近使用时间
        val totals = HashMap<String, Long>()
        val lastUsed = HashMap<String, Long>()
        for (st in raw) {
            val pkg = st.packageName ?: continue
            val fg = st.totalTimeInForeground
            if (fg <= 0L) continue
            totals[pkg] = (totals[pkg] ?: 0L) + fg
            lastUsed[pkg] = maxOf(lastUsed[pkg] ?: 0L, st.lastTimeUsed)
        }

        val pm = context.packageManager
        val sorted = totals.entries
            .sortedByDescending { it.value }
            .take(limit.coerceIn(1, 100))

        return ok(
            buildJsonObject {
                put("ok", true)
                put("windowHours", boundedHours)
                put("count", sorted.size)
                put("apps", buildJsonArray {
                    for ((pkg, ms) in sorted) {
                        val label = runCatching {
                            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                        }.getOrDefault(pkg)
                        add(buildJsonObject {
                            put("packageName", pkg)
                            put("appName", label)
                            put("foregroundMs", ms)
                            put("foregroundMinutes", (ms / 60_000.0 * 10).roundToInt() / 10.0)
                            put("lastTimeUsedMs", lastUsed[pkg] ?: 0L)
                            put("lastTimeUsedIso", formatIso(lastUsed[pkg] ?: 0L))
                        })
                    }
                })
            },
        )
    }

    /** 读取电量、充电状态、网络类型、内存、存储空间与设备型号（零敏感权限，随时可查）。 */
    fun getDeviceInfo(context: Context): BackendResult {
        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = (batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val batteryPct = if (level >= 0) ((level * 100f) / scale).roundToInt().coerceIn(0, 100) else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val plugged = when (batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) {
            BatteryManager.BATTERY_PLUGGED_AC -> "ac"
            BatteryManager.BATTERY_PLUGGED_USB -> "usb"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"
            else -> "none"
        }
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNet = cm?.activeNetwork
        val caps = if (activeNet != null) cm.getNetworkCapabilities(activeNet) else null
        val netType = when {
            caps == null -> "none"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            else -> "other"
        }
        val internetValidated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        runCatching { am?.getMemoryInfo(memInfo) }

        val statDir = runCatching { Environment.getDataDirectory() }.getOrDefault(context.filesDir)
        val statFs = runCatching { StatFs(statDir.path) }.getOrNull()
        val freeGb = statFs?.let { (it.availableBytes / (1024.0 * 1024.0 * 1024.0) * 100).roundToInt() / 100.0 }
        val totalGb = statFs?.let { (it.totalBytes / (1024.0 * 1024.0 * 1024.0) * 100).roundToInt() / 100.0 }

        return ok(
            buildJsonObject {
                put("ok", true)
                put("manufacturer", Build.MANUFACTURER.orEmpty())
                put("model", Build.MODEL.orEmpty())
                put("androidVersion", Build.VERSION.RELEASE.orEmpty())
                put("sdkInt", Build.VERSION.SDK_INT)
                put("battery", buildJsonObject {
                    put("percent", batteryPct)
                    put("charging", charging)
                    put("plugged", plugged)
                    if (tempTenths != Int.MIN_VALUE) put("temperatureC", tempTenths / 10.0)
                })
                put("network", buildJsonObject {
                    put("connected", internetValidated)
                    put("type", netType)
                    put("metered", cm?.isActiveNetworkMetered ?: false)
                })
                put("memory", buildJsonObject {
                    put("availableMb", memInfo.availMem / (1024L * 1024L))
                    put("totalMb", memInfo.totalMem / (1024L * 1024L))
                    put("lowMemory", memInfo.lowMemory)
                })
                if (freeGb != null && totalGb != null) {
                    put("storage", buildJsonObject {
                        put("freeGb", freeGb)
                        put("totalGb", totalGb)
                    })
                }
            },
        )
    }

    // ------------------------------------------------------------- 5) 个人数据直连（通讯录/日历/短信/定位）

    fun searchContacts(context: Context, query: String = "", limit: Int = 30): BackendResult {
        if (!hasPerm(context, Manifest.permission.READ_CONTACTS)) {
            return err("未授予「通讯录」权限，请先在 QuayBot「设置 → 系统 → 权限设置」中一键授权。")
        }
        val q = query.trim().lowercase()
        val bounded = limit.coerceIn(1, 100)
        val grouped = LinkedHashMap<String, MutableSet<String>>()
        return runCatching {
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
            )
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC",
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty().trim() else ""
                    val num = if (numIdx >= 0) cursor.getString(numIdx).orEmpty().trim() else ""
                    if (name.isEmpty() && num.isEmpty()) continue
                    if (q.isNotEmpty() && !name.lowercase().contains(q) && !num.replace(" ", "").contains(q)) {
                        continue
                    }
                    val key = name.ifEmpty { num }
                    val set = grouped.getOrPut(key) { LinkedHashSet() }
                    if (num.isNotEmpty()) set += num
                    if (grouped.size >= bounded && key !in grouped) break
                }
            }
            val list = grouped.entries.take(bounded)
            ok(
                buildJsonObject {
                    put("ok", true)
                    put("count", list.size)
                    put("contacts", buildJsonArray {
                        for ((name, nums) in list) {
                            add(buildJsonObject {
                                put("name", name)
                                put("phones", buildJsonArray {
                                    nums.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                                })
                            })
                        }
                    })
                },
            )
        }.getOrElse { e ->
            err("读取通讯录失败: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun listCalendarEvents(context: Context, daysAhead: Int = 7, daysBack: Int = 1, limit: Int = 30): BackendResult {
        if (!hasPerm(context, Manifest.permission.READ_CALENDAR)) {
            return err("未授予「日历」权限，请先在 QuayBot「设置 → 系统 → 权限设置」中一键授权。")
        }
        val now = System.currentTimeMillis()
        val startMs = now - daysBack.coerceIn(0, 90) * 86_400_000L
        val endMs = now + daysAhead.coerceIn(1, 365) * 86_400_000L
        val bounded = limit.coerceIn(1, 100)
        return runCatching {
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
                .appendPath(startMs.toString())
                .appendPath(endMs.toString())
                .build()
            val projection = arrayOf(
                CalendarContract.Instances.EVENT_ID,
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.EVENT_LOCATION,
                CalendarContract.Instances.DESCRIPTION,
                CalendarContract.Instances.ALL_DAY,
            )
            val rows = mutableListOf<JsonObject>()
            context.contentResolver.query(
                uri,
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { c ->
                val idIdx = c.getColumnIndex(CalendarContract.Instances.EVENT_ID)
                val titleIdx = c.getColumnIndex(CalendarContract.Instances.TITLE)
                val beginIdx = c.getColumnIndex(CalendarContract.Instances.BEGIN)
                val endIdx = c.getColumnIndex(CalendarContract.Instances.END)
                val locIdx = c.getColumnIndex(CalendarContract.Instances.EVENT_LOCATION)
                val descIdx = c.getColumnIndex(CalendarContract.Instances.DESCRIPTION)
                val allDayIdx = c.getColumnIndex(CalendarContract.Instances.ALL_DAY)
                while (c.moveToNext() && rows.size < bounded) {
                    val b = if (beginIdx >= 0) c.getLong(beginIdx) else 0L
                    val e = if (endIdx >= 0) c.getLong(endIdx) else 0L
                    rows += buildJsonObject {
                        if (idIdx >= 0) put("eventId", c.getLong(idIdx))
                        put("title", if (titleIdx >= 0) c.getString(titleIdx).orEmpty() else "")
                        put("startTimeMs", b)
                        put("endTimeMs", e)
                        put("startIso", formatIso(b))
                        put("endIso", formatIso(e))
                        val loc = if (locIdx >= 0) c.getString(locIdx).orEmpty() else ""
                        if (loc.isNotEmpty()) put("location", loc)
                        val desc = if (descIdx >= 0) c.getString(descIdx).orEmpty() else ""
                        if (desc.isNotEmpty()) put("description", desc.take(300))
                        put("allDay", allDayIdx >= 0 && c.getInt(allDayIdx) == 1)
                    }
                }
            }
            ok(
                buildJsonObject {
                    put("ok", true)
                    put("count", rows.size)
                    put("events", kotlinx.serialization.json.JsonArray(rows))
                },
            )
        }.getOrElse { e ->
            err("读取日历事件失败: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun createCalendarEvent(
        context: Context,
        title: String,
        startTimeMs: Long,
        endTimeMs: Long? = null,
        description: String = "",
        location: String = "",
        allDay: Boolean = false,
    ): BackendResult {
        if (!hasPerm(context, Manifest.permission.WRITE_CALENDAR) || !hasPerm(context, Manifest.permission.READ_CALENDAR)) {
            return err("未授予「日历读写」权限，请先在 QuayBot「设置 → 系统 → 权限设置」中一键授权。")
        }
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return err("日程标题 title 不能为空")
        val resolvedEnd = (endTimeMs ?: (startTimeMs + 3_600_000L)).coerceAtLeast(startTimeMs + 60_000L)

        return runCatching {
            val (calId, calName) = findPrimaryWritableCalendar(context)
                ?: return@runCatching err("未找到手机上可写入的本地/同步日历账户，请先在系统日历中启用一个账户")
            val values = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calId)
                put(CalendarContract.Events.TITLE, cleanTitle)
                put(CalendarContract.Events.DTSTART, startTimeMs)
                put(CalendarContract.Events.DTEND, resolvedEnd)
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                put(CalendarContract.Events.ALL_DAY, if (allDay) 1 else 0)
                if (description.isNotBlank()) put(CalendarContract.Events.DESCRIPTION, description.trim())
                if (location.isNotBlank()) put(CalendarContract.Events.EVENT_LOCATION, location.trim())
            }
            val inserted = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                ?: return@runCatching err("系统日历拒绝写入日程")
            val eventId = inserted.lastPathSegment?.toLongOrNull() ?: -1L
            ok(
                buildJsonObject {
                    put("ok", true)
                    put("eventId", eventId)
                    put("calendarName", calName)
                    put("title", cleanTitle)
                    put("startIso", formatIso(startTimeMs))
                    put("endIso", formatIso(resolvedEnd))
                },
            )
        }.getOrElse { e ->
            err("创建日历事件失败: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun findPrimaryWritableCalendar(context: Context): Pair<Long, String>? {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.IS_PRIMARY,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
        )
        val selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?"
        val selectionArgs = arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString())
        var fallback: Pair<Long, String>? = null
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null,
        )?.use { c ->
            val idIdx = c.getColumnIndex(CalendarContract.Calendars._ID)
            val nameIdx = c.getColumnIndex(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
            val priIdx = c.getColumnIndex(CalendarContract.Calendars.IS_PRIMARY)
            while (c.moveToNext()) {
                val id = if (idIdx >= 0) c.getLong(idIdx) else continue
                val name = if (nameIdx >= 0) c.getString(nameIdx).orEmpty() else "Calendar"
                val primary = priIdx >= 0 && c.getInt(priIdx) == 1
                if (primary) return id to name
                if (fallback == null) fallback = id to name
            }
        }
        return fallback
    }

    fun listSms(context: Context, query: String = "", box: String = "inbox", limit: Int = 20): BackendResult {
        if (!hasPerm(context, Manifest.permission.READ_SMS)) {
            return err("未授予「短信读取」权限，请先在 QuayBot「设置 → 系统 → 权限设置」中一键授权。")
        }
        val uri = when (box.trim().lowercase()) {
            "sent" -> Telephony.Sms.Sent.CONTENT_URI
            "all" -> Telephony.Sms.CONTENT_URI
            else -> Telephony.Sms.Inbox.CONTENT_URI
        }
        val q = query.trim().lowercase()
        val bounded = limit.coerceIn(1, 50)
        return runCatching {
            val projection = arrayOf(
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
                Telephony.Sms.TYPE,
                Telephony.Sms.READ,
            )
            val rows = mutableListOf<JsonObject>()
            context.contentResolver.query(uri, projection, null, null, "${Telephony.Sms.DATE} DESC")?.use { c ->
                val addrIdx = c.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = c.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = c.getColumnIndex(Telephony.Sms.DATE)
                val typeIdx = c.getColumnIndex(Telephony.Sms.TYPE)
                val readIdx = c.getColumnIndex(Telephony.Sms.READ)
                while (c.moveToNext() && rows.size < bounded) {
                    val addr = if (addrIdx >= 0) c.getString(addrIdx).orEmpty() else ""
                    val body = if (bodyIdx >= 0) c.getString(bodyIdx).orEmpty() else ""
                    if (q.isNotEmpty() && !addr.lowercase().contains(q) && !body.lowercase().contains(q)) {
                        continue
                    }
                    val dateMs = if (dateIdx >= 0) c.getLong(dateIdx) else 0L
                    val type = when (if (typeIdx >= 0) c.getInt(typeIdx) else 0) {
                        Telephony.Sms.MESSAGE_TYPE_INBOX -> "inbox"
                        Telephony.Sms.MESSAGE_TYPE_SENT -> "sent"
                        else -> "other"
                    }
                    rows += buildJsonObject {
                        put("address", addr)
                        put("body", body.take(600))
                        put("dateMs", dateMs)
                        put("dateIso", formatIso(dateMs))
                        put("type", type)
                        put("read", readIdx >= 0 && c.getInt(readIdx) == 1)
                    }
                }
            }
            ok(
                buildJsonObject {
                    put("ok", true)
                    put("count", rows.size)
                    put("messages", kotlinx.serialization.json.JsonArray(rows))
                },
            )
        }.getOrElse { e ->
            err("读取短信失败: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    @SuppressLint("MissingPermission")
    fun getLocation(context: Context): BackendResult {
        val hasFine = hasPerm(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val hasCoarse = hasPerm(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (!hasFine && !hasCoarse) {
            return err("未授予「定位」权限，请先在 QuayBot「设置 → 系统 → 权限设置」中一键授权。")
        }
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return err("LocationManager 不可用")
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }
        var best: Location? = null
        for (p in providers) {
            val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: continue
            if (best == null || loc.time > best.time) {
                best = loc
            }
        }
        if (best == null) {
            return err("暂无可用定位缓存（请确认手机已开启定位服务）")
        }
        val ageSec = ((System.currentTimeMillis() - best.time) / 1000L).coerceAtLeast(0L)
        return ok(
            buildJsonObject {
                put("ok", true)
                put("latitude", best.latitude)
                put("longitude", best.longitude)
                put("accuracyMeters", best.accuracy)
                put("provider", best.provider.orEmpty())
                put("timeMs", best.time)
                put("ageSeconds", ageSec)
            },
        )
    }

    // ------------------------------------------------------------- 纯工具函数（JVM 可单测）

    /** 将用户/模型传入的路径解析到 `sdcardRoot` 内，严格拦截 `..` 越界穿越。 */
    internal fun resolveSdcardPath(sdcardRoot: File, rawPath: String): File? {
        val rootCanon = runCatching { sdcardRoot.canonicalFile }.getOrElse { return null }
        val normalized = rawPath.trim()
            .removePrefix("/storage/emulated/0")
            .removePrefix("/sdcard")
            .trimStart('/')
        val candidate = if (normalized.isEmpty()) rootCanon else File(rootCanon, normalized)
        val candCanon = runCatching { candidate.canonicalFile }.getOrElse { return null }
        val rootPath = rootCanon.path.trimEnd(File.separatorChar)
        val candPath = candCanon.path
        if (candPath != rootPath && !candPath.startsWith("$rootPath${File.separatorChar}")) {
            return null
        }
        return candCanon
    }

    internal fun toVirtualSdcardPath(sdcardRoot: File, file: File): String {
        val rootPath = runCatching { sdcardRoot.canonicalPath }.getOrDefault(sdcardRoot.path).trimEnd(File.separatorChar)
        val filePath = runCatching { file.canonicalPath }.getOrDefault(file.path)
        if (filePath == rootPath) return "/sdcard"
        val rel = filePath.removePrefix(rootPath).trimStart(File.separatorChar)
        return "/sdcard/$rel"
    }

    /** 将 `["mon","wed","fri"]` / `["1","3","5"]`（1=周一..7=周日）映射为 `Calendar.MONDAY..SUNDAY`。 */
    internal fun parseAlarmDays(days: List<String>): List<Int> {
        val out = LinkedHashSet<Int>()
        for (raw in days) {
            when (raw.trim().lowercase()) {
                "mon", "monday", "1", "周一", "星期一" -> out += Calendar.MONDAY
                "tue", "tuesday", "2", "周二", "星期二" -> out += Calendar.TUESDAY
                "wed", "wednesday", "3", "周三", "星期三" -> out += Calendar.WEDNESDAY
                "thu", "thursday", "4", "周四", "星期四" -> out += Calendar.THURSDAY
                "fri", "friday", "5", "周五", "星期五" -> out += Calendar.FRIDAY
                "sat", "saturday", "6", "周六", "星期六" -> out += Calendar.SATURDAY
                "sun", "sunday", "7", "0", "周日", "周天", "星期日", "星期天" -> out += Calendar.SUNDAY
            }
        }
        return out.toList()
    }

    internal fun percentToBrightness(percent: Int): Int =
        ((percent.coerceIn(0, 100) / 100f) * 255f).roundToInt().coerceIn(1, 255)

    internal fun brightnessToPercent(brightness: Int): Int =
        ((brightness.coerceIn(0, 255) / 255f) * 100f).roundToInt().coerceIn(0, 100)

    private fun hasPerm(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun formatIso(epochMs: Long): String {
        if (epochMs <= 0L) return ""
        return SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date(epochMs))
    }

    private fun ok(payload: JsonObject) = BackendResult(ok = true, payload = payload)

    private fun err(message: String) = BackendResult(
        ok = false,
        payload = buildJsonObject {
            put("ok", false)
            put("error", message)
        },
        error = message,
    )
}
