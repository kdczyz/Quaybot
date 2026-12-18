package com.dsh.remote.localdsh

import android.content.Context

/**
 * 本机 DSH 运行偏好设置（与 GatewayViewModel 共享 `dsh-remote` SharedPreferences）。
 */
object LocalDshPrefs {
    const val PREF_FILE = "dsh-remote"
    const val KEY_POWER_SAVE = "local_dsh_power_save"
    const val KEY_BUNDLE_MIRROR = "local_dsh_bundle_mirror_base"
    const val KEY_DESIRED_RUNNING = "local_dsh_desired_running"
    const val KEY_LAST_PORT = "local_dsh_last_port"

    /**
     * 省电模式（默认关闭 = false）：
     * - 关闭（默认）：平时退出 App 或划掉后台任务卡片都不会停止本机 DSH，保持后台运行；
     * - 开启：切后台仍保活，但退出 App 或划掉后台任务卡片时自动停止本机 DSH 进程与前台服务。
     */
    fun isPowerSaveEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .getBoolean(KEY_POWER_SAVE, false)

    fun setPowerSaveEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_POWER_SAVE, enabled)
            .apply()
    }

    /** 用户可选配置的预构建整包加速源基址（留空时自动走大陆多镜像源 + GitHub Releases 直链）。 */
    fun getBundleMirrorBase(context: Context): String =
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .getString(KEY_BUNDLE_MIRROR, "").orEmpty().trim()

    fun setBundleMirrorBase(context: Context, url: String) {
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_BUNDLE_MIRROR, url.trim())
            .apply()
    }

    /**
     * 本机 DSH 是否处于「用户期望运行」状态。
     *
     * 该标记持久化在 SharedPreferences 中，进程被系统回收后仍可读：
     * LocalDshService 被 START_STICKY 重建时据此重新拉起 PRoot / Node 进程，
     * 避免只恢复一条「运行中」通知、实际后台 DSH 已经不在的情况。
     */
    fun isDesiredRunning(context: Context): Boolean =
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .getBoolean(KEY_DESIRED_RUNNING, false)

    fun setDesiredRunning(context: Context, desired: Boolean) {
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DESIRED_RUNNING, desired)
            .apply()
    }

    /** 最近一次成功运行的本机 DSH 端口，供服务重建时优先复用。 */
    fun getLastPort(context: Context): Int =
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .getInt(KEY_LAST_PORT, 0)

    fun setLastPort(context: Context, port: Int) {
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_LAST_PORT, port.coerceIn(0, 65535))
            .apply()
    }

    /** 判定退出/划掉 App 时是否应当停止本机 DSH。 */
    fun shouldStopOnAppExit(powerSaveEnabled: Boolean): Boolean = powerSaveEnabled
}
