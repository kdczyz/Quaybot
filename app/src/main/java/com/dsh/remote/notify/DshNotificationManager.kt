package com.dsh.remote.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.dsh.remote.R
import com.dsh.remote.ui.MainActivity
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** 原生系统通知事件类型（对应 6 类核心场景）。 */
enum class NotificationEventKind {
    /** 任务完成 */
    COMPLETED,
    /** 任务中断 / 已停止 / 被阻塞 */
    INTERRUPTED,
    /** 任务报错 / 运行失败 */
    ERROR,
    /** 需要审批 / 行动确认 / 计划审查 */
    APPROVAL,
    /** 提问问题（ask_user_question） */
    QUESTION,
    /** 网关连接状态变化（断开重连 / 恢复连接） */
    GATEWAY_STATUS,
}

/** 一次待投递的系统通知事件。 */
data class DshNotificationEvent(
    val kind: NotificationEventKind,
    val sessionId: String,
    val sessionTitle: String = "",
    val title: String,
    val body: String,
    val dedupKey: String,
    val entryId: String = "",
    val hostName: String = "",
)

/** 本地持久化的手机通知偏好设置（默认全开）。 */
data class NotificationPreferences(
    val enabled: Boolean = true,
    val notifyCompleted: Boolean = true,
    val notifyInterrupted: Boolean = true,
    val notifyError: Boolean = true,
    val notifyApproval: Boolean = true,
    val notifyQuestion: Boolean = true,
    val notifyGatewayStatus: Boolean = true,
    /** App 在前台且正停留在同一会话时是否仍然弹出系统通知。 */
    val notifyInForeground: Boolean = false,
    /** 退后台时挂载低打扰前台服务保活 WebSocket，避免收不到通知。 */
    val backgroundKeepAlive: Boolean = true,
) {
    fun allows(kind: NotificationEventKind): Boolean {
        if (!enabled) return false
        return when (kind) {
            NotificationEventKind.COMPLETED -> notifyCompleted
            NotificationEventKind.INTERRUPTED -> notifyInterrupted
            NotificationEventKind.ERROR -> notifyError
            NotificationEventKind.APPROVAL -> notifyApproval
            NotificationEventKind.QUESTION -> notifyQuestion
            NotificationEventKind.GATEWAY_STATUS -> notifyGatewayStatus
        }
    }
}

/**
 * 原生 Android 系统通知中枢：
 * - 负责创建分级 NotificationChannel（审批/提问高优、报错/中断高优、任务完成默认、后台保活静默）；
 * - 负责去重防抖、前台同会话抑制、按会话管理通知 ID、点击通知直达对应会话；
 * - 负责 Android 13+ 权限状态检测与系统设置跳转。
 */
object DshNotificationManager {

    const val CHANNEL_INTERACTION = "dsh_task_interaction"
    const val CHANNEL_ALERT = "dsh_task_alert"
    const val CHANNEL_COMPLETED = "dsh_task_done"
    const val CHANNEL_GATEWAY = "dsh_gateway_status"
    const val CHANNEL_KEEP_ALIVE = "dsh_keep_alive"

    const val EXTRA_SESSION_ID = "dsh_notify_session_id"
    const val EXTRA_ENTRY_ID = "dsh_notify_entry_id"
    const val EXTRA_KIND = "dsh_notify_kind"

    const val KEEP_ALIVE_NOTIFICATION_ID = 10001
    private const val GROUP_KEY_TASKS = "com.dsh.remote.TASKS"

    private const val PREF_FILE = "dsh-remote"
    private const val KEY_ENABLED = "notify_enabled"
    private const val KEY_COMPLETED = "notify_completed"
    private const val KEY_INTERRUPTED = "notify_interrupted"
    private const val KEY_ERROR = "notify_error"
    private const val KEY_APPROVAL = "notify_approval"
    private const val KEY_QUESTION = "notify_question"
    private const val KEY_GATEWAY_STATUS = "notify_gateway_status"
    private const val KEY_FOREGROUND = "notify_foreground"
    private const val KEY_KEEP_ALIVE = "notify_keep_alive"
    private const val KEY_PERMISSION_ASKED = "notify_permission_asked"

    private val channelsReady = AtomicBoolean(false)

    /** 应用当前是否处于前台（由 MainActivity ON_RESUME / ON_STOP 维护）。 */
    @Volatile
    var isAppInForeground: Boolean = true

    /** 用户当前正在查看的会话 ID（由 GatewayViewModel / LiveSession 维护）。 */
    @Volatile
    var activeSessionId: String = ""

    /** 去重表：dedupKey -> 上次投递时间戳（ms）。 */
    private val recentDelivered = ConcurrentHashMap<String, Long>()

    /** 记录每个会话投递过的通知 ID，切回该会话时自动清理通知栏。 */
    private val activeNotifIdsBySession = ConcurrentHashMap<String, MutableSet<Int>>()

    fun ensureChannels(context: Context) {
        if (channelsReady.get()) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val interaction = NotificationChannel(
                CHANNEL_INTERACTION,
                "需要处理（审批与提问）",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "工具调用审批、行动确认、计划审查、AI 提问等待回复"
                enableVibration(true)
                enableLights(true)
            }
            val alert = NotificationChannel(
                CHANNEL_ALERT,
                "任务异常（报错与中断）",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "任务运行报错、意外中断或停止提醒"
                enableVibration(true)
                enableLights(true)
            }
            val completed = NotificationChannel(
                CHANNEL_COMPLETED,
                "任务完成",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "AI 任务执行完成通知"
                enableVibration(true)
            }
            val gateway = NotificationChannel(
                CHANNEL_GATEWAY,
                "网关连接状态",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "网关断线重连与恢复连接状态通知"
                enableVibration(true)
            }
            val keepAlive = NotificationChannel(
                CHANNEL_KEEP_ALIVE,
                "后台连接保活",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "保持远程网关连接以实时接收任务完成、审批与报错通知（静默）"
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            nm.createNotificationChannels(listOf(interaction, alert, completed, gateway, keepAlive))
        }
        channelsReady.set(true)
    }

    fun loadPrefs(context: Context): NotificationPreferences {
        val sp = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        return NotificationPreferences(
            enabled = sp.getBoolean(KEY_ENABLED, true),
            notifyCompleted = sp.getBoolean(KEY_COMPLETED, true),
            notifyInterrupted = sp.getBoolean(KEY_INTERRUPTED, true),
            notifyError = sp.getBoolean(KEY_ERROR, true),
            notifyApproval = sp.getBoolean(KEY_APPROVAL, true),
            notifyQuestion = sp.getBoolean(KEY_QUESTION, true),
            notifyGatewayStatus = sp.getBoolean(KEY_GATEWAY_STATUS, true),
            notifyInForeground = sp.getBoolean(KEY_FOREGROUND, false),
            backgroundKeepAlive = sp.getBoolean(KEY_KEEP_ALIVE, true),
        )
    }

    fun savePrefs(context: Context, prefs: NotificationPreferences) {
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, prefs.enabled)
            .putBoolean(KEY_COMPLETED, prefs.notifyCompleted)
            .putBoolean(KEY_INTERRUPTED, prefs.notifyInterrupted)
            .putBoolean(KEY_ERROR, prefs.notifyError)
            .putBoolean(KEY_APPROVAL, prefs.notifyApproval)
            .putBoolean(KEY_QUESTION, prefs.notifyQuestion)
            .putBoolean(KEY_GATEWAY_STATUS, prefs.notifyGatewayStatus)
            .putBoolean(KEY_FOREGROUND, prefs.notifyInForeground)
            .putBoolean(KEY_KEEP_ALIVE, prefs.backgroundKeepAlive)
            .apply()
    }

    fun hasRequestedPermissionOnce(context: Context): Boolean =
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .getBoolean(KEY_PERMISSION_ASKED, false)

    fun markPermissionRequested(context: Context) {
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_PERMISSION_ASKED, true)
            .apply()
    }

    /** 检查当前系统是否允许本应用发送通知（含 Android 13+ POST_NOTIFICATIONS 与系统总开关）。 */
    fun hasNotificationPermission(context: Context): Boolean {
        val nmEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        if (!nmEnabled) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    /** 打开手机系统针对本应用的通知设置页。 */
    fun openSystemNotificationSettings(context: Context) {
        val intent = Intent().apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                action = Settings.ACTION_APP_NOTIFICATION_SETTINGS
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            } else {
                action = Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                data = android.net.Uri.fromParts("package", context.packageName, null)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    /**
     * 尝试发送系统通知（自动执行偏好判断、前台同会话抑制、去重与点击直达意图构建）。
     * @return 是否实际投递了系统通知。
     */
    fun postEvent(
        context: Context,
        event: DshNotificationEvent,
        forceDeliver: Boolean = false,
    ): Boolean {
        ensureChannels(context)
        val prefs = loadPrefs(context)
        if (!forceDeliver && !prefs.allows(event.kind)) return false
        if (!hasNotificationPermission(context)) return false

        // 前台抑制：用户正盯着同一个会话看时默认不弹系统横幅；切后台/锁屏/其他会话必定提醒；
        // 网关恢复/断开通知属于全局连接状态提醒，在后台或开启前台提醒时推送。
        val viewingSameSession = isAppInForeground &&
            event.sessionId.isNotBlank() &&
            event.sessionId == activeSessionId
        val suppressGatewayInFg = event.kind == NotificationEventKind.GATEWAY_STATUS &&
            isAppInForeground && !prefs.notifyInForeground
        if (!forceDeliver && (viewingSameSession && !prefs.notifyInForeground || suppressGatewayInFg)) {
            return false
        }

        // 去重窗口：避免 $events 与 session/follow 双通道对同一事件连发两条
        val now = System.currentTimeMillis()
        if (!forceDeliver && event.dedupKey.isNotBlank()) {
            val prev = recentDelivered[event.dedupKey]
            val dedupWindowMs = if (event.kind == NotificationEventKind.GATEWAY_STATUS) 4_000L else 12_000L
            if (prev != null && now - prev < dedupWindowMs) {
                return false
            }
            recentDelivered[event.dedupKey] = now
            if (recentDelivered.size > 200) {
                recentDelivered.entries.removeIf { now - it.value > 60_000L }
            }
        }

        val channelId = when (event.kind) {
            NotificationEventKind.APPROVAL, NotificationEventKind.QUESTION -> CHANNEL_INTERACTION
            NotificationEventKind.ERROR, NotificationEventKind.INTERRUPTED -> CHANNEL_ALERT
            NotificationEventKind.COMPLETED -> CHANNEL_COMPLETED
            NotificationEventKind.GATEWAY_STATUS -> CHANNEL_GATEWAY
        }
        val priority = when (event.kind) {
            NotificationEventKind.APPROVAL,
            NotificationEventKind.QUESTION,
            NotificationEventKind.ERROR,
            NotificationEventKind.INTERRUPTED,
            -> NotificationCompat.PRIORITY_HIGH
            NotificationEventKind.COMPLETED,
            NotificationEventKind.GATEWAY_STATUS,
            -> NotificationCompat.PRIORITY_DEFAULT
        }
        val accentColor = when (event.kind) {
            NotificationEventKind.COMPLETED -> 0xFF16A34A.toInt()
            NotificationEventKind.INTERRUPTED -> 0xFFF59E0B.toInt()
            NotificationEventKind.ERROR -> 0xFFDC2626.toInt()
            NotificationEventKind.APPROVAL -> 0xFFD97706.toInt()
            NotificationEventKind.QUESTION -> 0xFF2563EB.toInt()
            NotificationEventKind.GATEWAY_STATUS ->
                if (event.title.contains("断开") || event.title.contains("异常")) 0xFFF59E0B.toInt() else 0xFF16A34A.toInt()
        }

        val notifId = computeNotificationId(event)
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            action = "com.dsh.remote.OPEN_SESSION_NOTIFICATION"
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_SESSION_ID, event.sessionId)
            putExtra(EXTRA_ENTRY_ID, event.entryId)
            putExtra(EXTRA_KIND, event.kind.name)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notifId,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val subText = buildString {
            if (event.hostName.isNotBlank()) append(event.hostName)
            if (event.sessionTitle.isNotBlank()) {
                if (isNotEmpty()) append(" · ")
                append(event.sessionTitle.take(28))
            }
        }

        val bodyText = event.body.trim().ifBlank { event.title }
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_dsh)
            .setColor(accentColor)
            .setContentTitle(event.title)
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setPriority(priority)
            .setCategory(
                if (event.kind == NotificationEventKind.ERROR) NotificationCompat.CATEGORY_ERROR
                else NotificationCompat.CATEGORY_MESSAGE,
            )
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setContentIntent(pendingIntent)
            .setGroup(GROUP_KEY_TASKS)
            .setWhen(now)
            .setShowWhen(true)
        if (subText.isNotBlank()) {
            builder.setSubText(subText)
        }

        return try {
            NotificationManagerCompat.from(context).notify(notifId, builder.build())
            if (event.sessionId.isNotBlank()) {
                activeNotifIdsBySession
                    .computeIfAbsent(event.sessionId) { ConcurrentHashMap.newKeySet() }
                    .add(notifId)
            }
            true
        } catch (se: SecurityException) {
            android.util.Log.w("DshNotify", "postEvent blocked by SecurityException: ${se.message}")
            false
        }
    }

    /** 发送一条测试通知，便于用户在设置页立即验证系统横幅与点击跳转效果。 */
    fun sendTestNotification(context: Context, sessionId: String = "", hostName: String = ""): Boolean {
        return postEvent(
            context = context,
            event = DshNotificationEvent(
                kind = NotificationEventKind.APPROVAL,
                sessionId = sessionId,
                sessionTitle = "系统通知测试",
                title = "通知功能已就绪",
                body = "任务完成、中断、报错、审批与提问都会实时推送到手机通知栏，点击可直达对应会话。",
                dedupKey = "test:${System.currentTimeMillis()}",
                hostName = hostName,
            ),
            forceDeliver = true,
        )
    }

    /** 用户切回/打开指定会话时，自动清除该会话对应的未读通知。 */
    fun clearSessionNotifications(context: Context, sessionId: String) {
        if (sessionId.isBlank()) return
        val ids = activeNotifIdsBySession.remove(sessionId) ?: return
        val nm = NotificationManagerCompat.from(context)
        for (id in ids) {
            runCatching { nm.cancel(id) }
        }
    }

    /** 构建后台连接保活常驻通知（静默、低优先级）。 */
    fun buildKeepAliveNotification(
        context: Context,
        hostName: String,
        runningCount: Int,
    ): Notification {
        ensureChannels(context)
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            KEEP_ALIVE_NOTIFICATION_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = if (hostName.isNotBlank()) "已连接 $hostName" else "DSH 远程连接运行中"
        val text = if (runningCount > 0) {
            "有 $runningCount 个任务正在执行，完成或需审批时将及时通知"
        } else {
            "保持后台连接以实时接收任务状态、审批与提问通知"
        }
        return NotificationCompat.Builder(context, CHANNEL_KEEP_ALIVE)
            .setSmallIcon(R.drawable.ic_stat_dsh)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pi)
            .build()
    }

    private fun computeNotificationId(event: DshNotificationEvent): Int {
        // 审批与提问每张卡独立一条，方便同时挂起多张；完成/中断/报错按会话覆盖避免刷屏
        val seed = when (event.kind) {
            NotificationEventKind.APPROVAL, NotificationEventKind.QUESTION -> event.dedupKey.ifBlank {
                "${event.sessionId}:${event.kind.name}:${System.currentTimeMillis()}"
            }
            NotificationEventKind.COMPLETED,
            NotificationEventKind.INTERRUPTED,
            NotificationEventKind.ERROR,
            -> "${event.sessionId}:${event.kind.name}"
            // 网关状态通知按主机覆盖：恢复连接时自动顶替旧的“连接断开”通知
            NotificationEventKind.GATEWAY_STATUS -> "gateway:${event.entryId.ifBlank { event.hostName }}"
        }
        val hash = seed.hashCode() and 0x0FFFFFFF
        return 20000 + (hash % 50000)
    }
}
