package com.dsh.remote.update

import android.content.Context
import com.dsh.remote.BuildConfig

/** GitHub Release 中的单个附件元数据。 */
data class AppReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long = -1L,
    val contentType: String = "",
)

/** 解析后的 QuayBot Android 客户端 Release 信息。 */
data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val publishedAt: String = "",
    val prerelease: Boolean = false,
    val apkAsset: AppReleaseAsset? = null,
    val sha256Asset: AppReleaseAsset? = null,
) {
    /** 提取简洁的 1~2 行纯文本摘要，用于系统通知栏展示。 */
    fun notificationSummary(currentVersion: String): String {
        val cleaned = releaseNotes
            .lineSequence()
            .map { line ->
                line.trim()
                    .removePrefix("###")
                    .removePrefix("##")
                    .removePrefix("#")
                    .removePrefix("- ")
                    .removePrefix("* ")
                    .replace(Regex("""\[([^]]+)]\([^)]+\)"""), "$1")
                    .replace("**", "")
                    .replace("`", "")
                    .trim()
            }
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString(" · ")
        if (cleaned.isNotBlank()) return cleaned.take(140)
        return "当前版本 v${currentVersion.trimStart('v', 'V')}，点击查看更新内容并安装"
    }
}

/** 更新检查与下载流程状态。 */
enum class AppUpdateStatus {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    AVAILABLE,
    DOWNLOADING,
    READY_TO_INSTALL,
    ERROR,
}

/** 供 Compose UI 与 ViewModel 共享的客户端应用更新状态。 */
data class AppUpdateUiState(
    val currentVersion: String = BuildConfig.VERSION_NAME,
    val buildType: String = BuildConfig.BUILD_TYPE,
    val status: AppUpdateStatus = AppUpdateStatus.IDLE,
    val latestRelease: AppReleaseInfo? = null,
    val hasUpdate: Boolean = false,
    val downloadedApkPath: String? = null,
    val downloadProgress: Int = 0,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val downloadSourceLabel: String = "",
    val lastCheckedAt: Long = 0L,
    val errorMessage: String? = null,
    val showPromptDialog: Boolean = false,
    val needsUnknownSourcePermission: Boolean = false,
)

/** 本地持久化的应用更新偏好。 */
data class AppUpdatePreferences(
    /** 启动与后台存活期间自动检查 GitHub 最新版本。 */
    val autoCheckEnabled: Boolean = true,
    /** 用户点击「忽略此版本」后记录的版本号，自动检查不再打扰该版本。 */
    val ignoredVersion: String = "",
    /** 已经发过系统通知的版本号，避免同一版本重复推送通知栏。 */
    val lastNotifiedVersion: String = "",
    /** 上次成功完成更新检查的时间戳（ms）。 */
    val lastCheckedAt: Long = 0L,
)

/** 应用更新偏好的 SharedPreferences 读写（复用项目统一的 dsh-remote 存储文件）。 */
object AppUpdatePrefsStore {
    private const val PREF_FILE = "dsh-remote"
    private const val KEY_AUTO_CHECK = "app_update_auto_check"
    private const val KEY_IGNORED_VERSION = "app_update_ignored_version"
    private const val KEY_LAST_NOTIFIED_VERSION = "app_update_last_notified_version"
    private const val KEY_LAST_CHECKED_AT = "app_update_last_checked_at"

    fun load(context: Context): AppUpdatePreferences {
        val sp = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        return AppUpdatePreferences(
            autoCheckEnabled = sp.getBoolean(KEY_AUTO_CHECK, true),
            ignoredVersion = sp.getString(KEY_IGNORED_VERSION, "")?.trim().orEmpty(),
            lastNotifiedVersion = sp.getString(KEY_LAST_NOTIFIED_VERSION, "")?.trim().orEmpty(),
            lastCheckedAt = sp.getLong(KEY_LAST_CHECKED_AT, 0L),
        )
    }

    fun save(context: Context, prefs: AppUpdatePreferences) {
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_AUTO_CHECK, prefs.autoCheckEnabled)
            .putString(KEY_IGNORED_VERSION, prefs.ignoredVersion.trim())
            .putString(KEY_LAST_NOTIFIED_VERSION, prefs.lastNotifiedVersion.trim())
            .putLong(KEY_LAST_CHECKED_AT, prefs.lastCheckedAt)
            .apply()
    }
}
