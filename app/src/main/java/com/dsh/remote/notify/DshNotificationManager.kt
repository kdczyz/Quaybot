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
import com.dsh.remote.download.SavedDownload
import com.dsh.remote.ui.MainActivity
import com.dsh.remote.update.AppReleaseInfo
import com.dsh.remote.update.AppUpdateDownloader
import java.io.File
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
    /** BOT 工具/行动审批（来自 /botmode/api/state 的 approvals） */
    BOT_APPROVAL,
    /** BOT 提问（来自 state.questions） */
    BOT_QUESTION,
    /** BOT 申请人工接管（虚拟屏 state.screenHelps，NEED_HUMAN / HUMAN_TAKEOVER） */
    BOT_TAKEOVER,
    /** 客户端应用有新版本发布（GitHub Releases） */
    APP_UPDATE,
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
    /** 点击通知后进入 BOT 模式并定位到该 BOT / 群聊。 */
    val botId: String = "",
    val roomId: String = "",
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
    /** BOT 模式：工具/行动审批、提问、申请人工接管三类专属通知。 */
    val notifyBotApproval: Boolean = true,
    val notifyBotQuestion: Boolean = true,
    val notifyBotTakeover: Boolean = true,
    /** 客户端应用版本更新提醒（GitHub 新 Release）。 */
    val notifyAppUpdate: Boolean = true,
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
            NotificationEventKind.BOT_APPROVAL -> notifyBotApproval
            NotificationEventKind.BOT_QUESTION -> notifyBotQuestion
            NotificationEventKind.BOT_TAKEOVER -> notifyBotTakeover
            NotificationEventKind.APP_UPDATE -> notifyAppUpdate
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
    /** 产物下载进度与完成通知（低打扰，进度条常驻到落盘结束）。 */
    const val CHANNEL_DOWNLOAD = "dsh_download_progress"
    /** 本机 DSH 下载、安装与启动部署进度通知（低打扰常驻，完成后收敛）。 */
    const val CHANNEL_LOCAL_DSH_DEPLOY = "dsh_local_dsh_deploy"
    /** 本机 DSH 后台运行常驻通知（主机资源监控 + 点击弹窗关闭）。 */
    const val CHANNEL_LOCAL_DSH_RUNNING = "dsh_local_dsh_running"
    /** 流体云/灵动岛状态（常驻单例，必须可显示级别，否则部分 ROM 不提升为实况）。 */
    const val CHANNEL_ISLAND = "dsh_island"
    /** BOT 模式待处理事项（审批 / 提问 / 申请接管），高优提醒。 */
    const val CHANNEL_BOT = "dsh_bot_pending"
    /** 客户端版本更新提醒（GitHub 发布新版 APK）。 */
    const val CHANNEL_APP_UPDATE = "dsh_app_update"

    const val ACTION_OPEN_APP_UPDATE = "com.dsh.remote.OPEN_APP_UPDATE"

    const val EXTRA_SESSION_ID = "dsh_notify_session_id"
    const val EXTRA_ENTRY_ID = "dsh_notify_entry_id"
    const val EXTRA_KIND = "dsh_notify_kind"
    const val EXTRA_BOT_ID = "dsh_notify_bot_id"
    const val EXTRA_ROOM_ID = "dsh_notify_room_id"
    const val EXTRA_APP_UPDATE_VERSION = "dsh_notify_app_update_version"

    const val KEEP_ALIVE_NOTIFICATION_ID = 10001
    const val APP_UPDATE_NOTIFICATION_ID = 10086
    const val APP_UPDATE_DOWNLOAD_NOTIFICATION_ID = 10087
    private const val DOWNLOAD_NOTIFICATION_BASE = 90000
    private const val GROUP_KEY_TASKS = "com.dsh.remote.TASKS"

    private const val PREF_FILE = "dsh-remote"
    private const val KEY_ENABLED = "notify_enabled"
    private const val KEY_COMPLETED = "notify_completed"
    private const val KEY_INTERRUPTED = "notify_interrupted"
    private const val KEY_ERROR = "notify_error"
    private const val KEY_APPROVAL = "notify_approval"
    private const val KEY_QUESTION = "notify_question"
    private const val KEY_GATEWAY_STATUS = "notify_gateway_status"
    private const val KEY_BOT_APPROVAL = "notify_bot_approval"
    private const val KEY_BOT_QUESTION = "notify_bot_question"
    private const val KEY_BOT_TAKEOVER = "notify_bot_takeover"
    private const val KEY_APP_UPDATE = "notify_app_update"
    private const val KEY_FOREGROUND = "notify_foreground"
    private const val KEY_KEEP_ALIVE = "notify_keep_alive"
    private const val KEY_PERMISSION_ASKED = "notify_permission_asked"
    /** 已投递的下载通知 ID（进程被杀后下次启动可清理残留的常驻进度条）。 */
    private const val KEY_DOWNLOAD_NOTIF_IDS = "download_notif_ids"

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
    /** BOT 待办：dedupKey -> 投递过的通知 ID，待办处理掉后按 dedupKey 精确清除。 */
    private val activeNotifIdsByDedupKey = ConcurrentHashMap<String, MutableSet<Int>>()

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
            val download = NotificationChannel(
                CHANNEL_DOWNLOAD,
                "产物下载",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "产物下载进度与下载完成提醒，点击可直接打开下载好的文件"
                setShowBadge(true)
                enableVibration(false)
                setSound(null, null)
            }
            val localDshDeploy = NotificationChannel(
                CHANNEL_LOCAL_DSH_DEPLOY,
                "本机 DSH 部署",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "本机 DSH 后台下载、安装与启动部署进度通知"
                setShowBadge(true)
                enableVibration(false)
                setSound(null, null)
            }
            val localDshRunning = NotificationChannel(
                CHANNEL_LOCAL_DSH_RUNNING,
                "本机 DSH 后台运行",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "本机 DSH 后台常驻状态与主机 CPU / 内存 / 网络速率，点击可关闭"
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            val island = NotificationChannel(
                CHANNEL_ISLAND,
                "流体云运行状态",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "会话运行状态：多任务计数、当前动作、待审批提问与今日工作统计（静默常驻）"
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            val bot = NotificationChannel(
                CHANNEL_BOT,
                "BOT 待处理（审批·提问·接管）",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "BOT 需要工具审批、向你提问或申请人工接管虚拟屏时发送高优提醒"
                enableVibration(true)
                enableLights(true)
            }
            val appUpdate = NotificationChannel(
                CHANNEL_APP_UPDATE,
                "应用版本更新",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "检测到 GitHub 发布新版本客户端安装包时发送提醒，点击可查看更新详情并安装"
                setShowBadge(true)
                enableVibration(true)
            }
            nm.createNotificationChannels(
                listOf(
                    interaction, alert, completed, gateway, keepAlive, download,
                    localDshDeploy, localDshRunning, island, bot, appUpdate,
                ),
            )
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
            notifyBotApproval = sp.getBoolean(KEY_BOT_APPROVAL, true),
            notifyBotQuestion = sp.getBoolean(KEY_BOT_QUESTION, true),
            notifyBotTakeover = sp.getBoolean(KEY_BOT_TAKEOVER, true),
            notifyAppUpdate = sp.getBoolean(KEY_APP_UPDATE, true),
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
            .putBoolean(KEY_BOT_APPROVAL, prefs.notifyBotApproval)
            .putBoolean(KEY_BOT_QUESTION, prefs.notifyBotQuestion)
            .putBoolean(KEY_BOT_TAKEOVER, prefs.notifyBotTakeover)
            .putBoolean(KEY_APP_UPDATE, prefs.notifyAppUpdate)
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
            NotificationEventKind.BOT_APPROVAL,
            NotificationEventKind.BOT_QUESTION,
            NotificationEventKind.BOT_TAKEOVER,
            -> CHANNEL_BOT
            NotificationEventKind.APP_UPDATE -> CHANNEL_APP_UPDATE
        }
        val priority = when (event.kind) {
            NotificationEventKind.APPROVAL,
            NotificationEventKind.QUESTION,
            NotificationEventKind.ERROR,
            NotificationEventKind.INTERRUPTED,
            NotificationEventKind.BOT_APPROVAL,
            NotificationEventKind.BOT_QUESTION,
            NotificationEventKind.BOT_TAKEOVER,
            -> NotificationCompat.PRIORITY_HIGH
            NotificationEventKind.COMPLETED,
            NotificationEventKind.GATEWAY_STATUS,
            NotificationEventKind.APP_UPDATE,
            -> NotificationCompat.PRIORITY_DEFAULT
        }
        val accentColor = when (event.kind) {
            NotificationEventKind.COMPLETED -> 0xFF16A34A.toInt()
            NotificationEventKind.INTERRUPTED -> 0xFFF59E0B.toInt()
            NotificationEventKind.ERROR -> 0xFFDC2626.toInt()
            NotificationEventKind.APPROVAL -> 0xFFD97706.toInt()
            NotificationEventKind.QUESTION -> 0xFF2563EB.toInt()
            NotificationEventKind.BOT_APPROVAL -> 0xFFD97706.toInt()
            NotificationEventKind.BOT_QUESTION -> 0xFF2563EB.toInt()
            NotificationEventKind.BOT_TAKEOVER -> 0xFFDC2626.toInt()
            NotificationEventKind.APP_UPDATE -> 0xFF2563EB.toInt()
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
            if (event.botId.isNotBlank()) putExtra(EXTRA_BOT_ID, event.botId)
            if (event.roomId.isNotBlank()) putExtra(EXTRA_ROOM_ID, event.roomId)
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
                when (event.kind) {
                    NotificationEventKind.ERROR -> NotificationCompat.CATEGORY_ERROR
                    NotificationEventKind.APPROVAL, NotificationEventKind.QUESTION,
                    NotificationEventKind.BOT_APPROVAL, NotificationEventKind.BOT_QUESTION,
                    NotificationEventKind.BOT_TAKEOVER,
                    -> NotificationCompat.CATEGORY_MESSAGE
                    else -> NotificationCompat.CATEGORY_STATUS
                },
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
            if (event.dedupKey.isNotBlank() && event.kind in setOf(
                    NotificationEventKind.BOT_APPROVAL,
                    NotificationEventKind.BOT_QUESTION,
                    NotificationEventKind.BOT_TAKEOVER,
                )
            ) {
                activeNotifIdsByDedupKey
                    .computeIfAbsent(event.dedupKey) { ConcurrentHashMap.newKeySet() }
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

    /** BOT 待办处理掉（从 state 消失）后，按类型 + 条目 id 精确清除对应通知。 */
    fun clearBotPendingNotification(context: Context, kind: NotificationEventKind, itemId: String) {
        if (itemId.isBlank()) return
        val prefix = when (kind) {
            NotificationEventKind.BOT_APPROVAL -> "bot:approval:"
            NotificationEventKind.BOT_QUESTION -> "bot:question:"
            NotificationEventKind.BOT_TAKEOVER -> "bot:takeover:"
            else -> return
        }
        val nm = NotificationManagerCompat.from(context)
        val iterator = activeNotifIdsByDedupKey.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key.startsWith(prefix) && entry.key.endsWith(":$itemId")) {
                entry.value.forEach { runCatching { nm.cancel(it) } }
                iterator.remove()
            }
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

    // =========================================================================
    // 产物下载：进度通知 + 完成通知（带「打开」动作）
    // =========================================================================

    /** 同一任务的下载通知复用同一个 ID，进度刷新不刷屏。 */
    fun downloadNotificationId(key: String): Int =
        DOWNLOAD_NOTIFICATION_BASE + (key.hashCode() and 0x3FFF)

    private fun rememberDownloadNotification(context: Context, id: Int) {
        val sp = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        val ids = sp.getStringSet(KEY_DOWNLOAD_NOTIF_IDS, emptySet()).orEmpty().toMutableSet()
        if (ids.add(id.toString())) {
            sp.edit().putStringSet(KEY_DOWNLOAD_NOTIF_IDS, ids).apply()
        }
    }

    private fun forgetDownloadNotification(context: Context, id: Int) {
        val sp = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        val ids = sp.getStringSet(KEY_DOWNLOAD_NOTIF_IDS, emptySet()).orEmpty().toMutableSet()
        if (ids.remove(id.toString())) {
            sp.edit().putStringSet(KEY_DOWNLOAD_NOTIF_IDS, ids).apply()
        }
    }

    /** App 启动时清理上次进程遗留的下载通知（下载随进程结束而中断，残留进度条会一直挂着）。 */
    fun clearStaleDownloads(context: Context) {
        val sp = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        val ids = sp.getStringSet(KEY_DOWNLOAD_NOTIF_IDS, emptySet()).orEmpty()
        val nm = NotificationManagerCompat.from(context)
        runCatching { nm.cancel(APP_UPDATE_DOWNLOAD_NOTIFICATION_ID) }
        if (ids.isEmpty()) return
        ids.forEach { raw -> raw.toIntOrNull()?.let { runCatching { nm.cancel(it) } } }
        sp.edit().putStringSet(KEY_DOWNLOAD_NOTIF_IDS, emptySet()).apply()
    }

    private fun buildOpenFileIntent(context: Context, saved: SavedDownload): Intent? {
        if (!saved.canOpen) return null
        val uri = runCatching { android.net.Uri.parse(saved.uriString) }.getOrNull() ?: return null
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, saved.mimeType.ifBlank { "application/octet-stream" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * 通知栏实时进度；[received]/[total] 中 total 未知时显示不确定进度条。
     * [speedBps]/[etaSeconds] 为实时速度与剩余秒数，未知传 null（不显示这两段）。
     */
    fun postDownloadProgress(
        context: Context,
        key: String,
        fileName: String,
        received: Long,
        total: Long,
        speedBps: Long? = null,
        etaSeconds: Long? = null,
    ): Boolean {
        ensureChannels(context)
        if (!loadPrefs(context).enabled) return false
        val prefs = com.dsh.remote.download.DownloadPrefsStore.load(context)
        if (!prefs.notifyProgress) return false
        if (!hasNotificationPermission(context)) return false

        // 总长未知时用渐近估算，保证通知栏也有可见百分比，而不是一直「下载中…」
        val pct = com.dsh.remote.download.DownloadFormat.percent(received, total)
            ?: com.dsh.remote.download.UnknownTotalProgress.estimatePercent(received)
        val body = buildString {
            append("$pct% · ")
            append(com.dsh.remote.download.DownloadFormat.sizeProgressText(received, total))
            val speed = com.dsh.remote.download.DownloadFormat.speedText(speedBps)
            if (speed.isNotBlank()) append(" · $speed")
            if (total > 0L) {
                val eta = com.dsh.remote.download.DownloadFormat.etaText(etaSeconds)
                if (eta.isNotBlank()) append(" · 剩余 $eta")
            }
        }
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            downloadNotificationId(key),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_DOWNLOAD)
            .setSmallIcon(R.drawable.ic_stat_dsh)
            .setColor(0xFF2563EB.toInt())
            .setContentTitle("正在下载 ${fileName.take(40)}")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setSubText("产物下载")
            .setProgress(100, pct, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(pi)
        return runCatching {
            NotificationManagerCompat.from(context)
                .notify(downloadNotificationId(key), builder.build())
            rememberDownloadNotification(context, downloadNotificationId(key))
            true
        }.getOrElse { false }
    }

    /** 下载完成：进度条收敛为完成态，标题栏与动作按钮都能一键打开已下载文件。 */
    fun postDownloadComplete(context: Context, key: String, saved: SavedDownload): Boolean {
        ensureChannels(context)
        if (!loadPrefs(context).enabled) {
            cancelDownload(context, key)
            return false
        }
        val prefs = com.dsh.remote.download.DownloadPrefsStore.load(context)
        if (!prefs.notifyCompleted) {
            cancelDownload(context, key)
            return false
        }
        if (!hasNotificationPermission(context)) {
            cancelDownload(context, key)
            return false
        }
        val openIntent = buildOpenFileIntent(context, saved)
        val notifId = downloadNotificationId(key)
        val contentPi = if (openIntent != null) {
            PendingIntent.getActivity(
                context,
                notifId,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } else {
            PendingIntent.getActivity(
                context,
                notifId,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val sizeText = com.dsh.remote.download.DownloadFormat.formatBytes(saved.sizeBytes)
        val body = "${saved.location} · $sizeText"
        val builder = NotificationCompat.Builder(context, CHANNEL_DOWNLOAD)
            .setSmallIcon(R.drawable.ic_stat_dsh)
            .setColor(0xFF16A34A.toInt())
            .setContentTitle("下载完成：${saved.fileName.take(40)}")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setSubText("产物下载")
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(contentPi)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
        if (openIntent != null) {
            builder.addAction(
                R.drawable.ic_stat_dsh,
                "打开",
                PendingIntent.getActivity(
                    context,
                    notifId + 7919,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }
        return runCatching {
            NotificationManagerCompat.from(context).notify(notifId, builder.build())
            rememberDownloadNotification(context, notifId)
            true
        }.getOrElse { false }
    }

    /** 下载失败：把常驻进度条收敛成一条可自动消失的失败提示。 */
    fun postDownloadFailed(context: Context, key: String, fileName: String, reason: String): Boolean {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return false
        val body = reason.ifBlank { "请检查网关连接后重试" }
        val builder = NotificationCompat.Builder(context, CHANNEL_DOWNLOAD)
            .setSmallIcon(R.drawable.ic_stat_dsh)
            .setColor(0xFFDC2626.toInt())
            .setContentTitle("下载失败：${fileName.take(40)}")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setOngoing(false)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(
                PendingIntent.getActivity(
                    context,
                    downloadNotificationId(key),
                    Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        return runCatching {
            NotificationManagerCompat.from(context).notify(downloadNotificationId(key), builder.build())
            rememberDownloadNotification(context, downloadNotificationId(key))
            true
        }.getOrElse { false }
    }

    /** 移除某任务的下载通知（完成后若关闭了完成通知也会调用）。 */
    fun cancelDownload(context: Context, key: String) {
        val id = downloadNotificationId(key)
        runCatching { NotificationManagerCompat.from(context).cancel(id) }
        forgetDownloadNotification(context, id)
    }

    // =========================================================================
    // 客户端应用更新：新版本发现通知 + 更新包下载进度与完成安装通知
    // =========================================================================

    /**
     * 发送「发现新版本」系统通知，点击后拉起 MainActivity 并自动打开应用内更新弹窗。
     * 固定通知 ID，后续更高版本会直接覆盖旧版本通知，不刷屏。
     */
    fun postAppUpdateAvailable(
        context: Context,
        release: AppReleaseInfo,
        currentVersion: String,
        forceDeliver: Boolean = false,
    ): Boolean {
        ensureChannels(context)
        val prefs = loadPrefs(context)
        if (!forceDeliver && !prefs.allows(NotificationEventKind.APP_UPDATE)) return false
        if (!hasNotificationPermission(context)) return false

        val openDialogIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_APP_UPDATE
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_APP_UPDATE_VERSION, release.versionName)
        }
        val contentPi = PendingIntent.getActivity(
            context,
            APP_UPDATE_NOTIFICATION_ID,
            openDialogIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val body = release.notificationSummary(currentVersion)
        val builder = NotificationCompat.Builder(context, CHANNEL_APP_UPDATE)
            .setSmallIcon(R.drawable.ic_stat_dsh)
            .setColor(0xFF2563EB.toInt())
            .setContentTitle("发现新版本 v${release.versionName}")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setSubText("QuayBot 更新")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setAutoCancel(true)
            .setContentIntent(contentPi)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .addAction(
                R.drawable.ic_stat_dsh,
                "查看更新",
                contentPi,
            )

        if (release.htmlUrl.isNotBlank()) {
            val browserIntent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(release.htmlUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            builder.addAction(
                R.drawable.ic_stat_dsh,
                "GitHub 页面",
                PendingIntent.getActivity(
                    context,
                    APP_UPDATE_NOTIFICATION_ID + 101,
                    browserIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }

        return try {
            NotificationManagerCompat.from(context).notify(APP_UPDATE_NOTIFICATION_ID, builder.build())
            true
        } catch (se: SecurityException) {
            android.util.Log.w("DshNotify", "postAppUpdateAvailable blocked: ${se.message}")
            false
        }
    }

    /** 通知栏展示更新 APK 下载进度（静默低打扰，复用固定通知 ID）。 */
    fun postAppUpdateDownloadProgress(
        context: Context,
        versionName: String,
        received: Long,
        total: Long,
        sourceLabel: String = "",
    ): Boolean {
        ensureChannels(context)
        if (!loadPrefs(context).enabled || !hasNotificationPermission(context)) return false
        val pct = if (total > 0L) ((received * 100L) / total).toInt().coerceIn(0, 100) else 0
        val indeterminate = total <= 0L
        val sizePart = com.dsh.remote.download.DownloadFormat.sizeProgressText(received, total)
        val body = buildString {
            if (!indeterminate) append("$pct% · ")
            append(sizePart)
            if (sourceLabel.isNotBlank()) append(" · $sourceLabel")
        }
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_APP_UPDATE
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_APP_UPDATE_VERSION, versionName)
        }
        val pi = PendingIntent.getActivity(
            context,
            APP_UPDATE_DOWNLOAD_NOTIFICATION_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_DOWNLOAD)
            .setSmallIcon(R.drawable.ic_stat_dsh)
            .setColor(0xFF2563EB.toInt())
            .setContentTitle("正在下载 QuayBot v$versionName")
            .setContentText(body)
            .setSubText("应用更新")
            .setProgress(100, pct, indeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(pi)
        return runCatching {
            NotificationManagerCompat.from(context).notify(APP_UPDATE_DOWNLOAD_NOTIFICATION_ID, builder.build())
            true
        }.getOrElse { false }
    }

    /** 更新 APK 下载完成：展示可点击直接安装（或回 App 弹窗安装）的完成通知。 */
    fun postAppUpdateReadyToInstall(
        context: Context,
        versionName: String,
        apkFile: File,
    ): Boolean {
        ensureChannels(context)
        if (!loadPrefs(context).enabled || !hasNotificationPermission(context)) return false
        val openDialogIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_APP_UPDATE
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_APP_UPDATE_VERSION, versionName)
        }
        val directInstall = if (AppUpdateDownloader.canRequestPackageInstalls(context)) {
            AppUpdateDownloader.buildInstallIntent(context, apkFile)
        } else {
            null
        }
        val contentIntent = directInstall ?: openDialogIntent
        val contentPi = PendingIntent.getActivity(
            context,
            APP_UPDATE_DOWNLOAD_NOTIFICATION_ID,
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val sizeText = com.dsh.remote.download.DownloadFormat.formatBytes(apkFile.length())
        val body = "安装包已下载完成（$sizeText），点击立即安装"
        val builder = NotificationCompat.Builder(context, CHANNEL_APP_UPDATE)
            .setSmallIcon(R.drawable.ic_stat_dsh)
            .setColor(0xFF16A34A.toInt())
            .setContentTitle("QuayBot v$versionName 已就绪")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setSubText("应用更新")
            .setAutoCancel(true)
            .setOngoing(false)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(contentPi)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .addAction(
                R.drawable.ic_stat_dsh,
                "立即安装",
                contentPi,
            )
        return runCatching {
            NotificationManagerCompat.from(context).notify(APP_UPDATE_DOWNLOAD_NOTIFICATION_ID, builder.build())
            true
        }.getOrElse { false }
    }

    /** 清除「发现新版本」提醒通知。 */
    fun cancelAppUpdateNotification(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(APP_UPDATE_NOTIFICATION_ID) }
    }

    /** 清除更新包下载进度/完成通知。 */
    fun cancelAppUpdateDownloadNotification(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(APP_UPDATE_DOWNLOAD_NOTIFICATION_ID) }
    }

    private fun computeNotificationId(event: DshNotificationEvent): Int {        // 审批与提问每张卡独立一条，方便同时挂起多张；完成/中断/报错按会话覆盖避免刷屏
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
            // BOT 待办每张卡独立一条，审批/提问/接管、乃至同类多条都互不覆盖。
            NotificationEventKind.BOT_APPROVAL,
            NotificationEventKind.BOT_QUESTION,
            NotificationEventKind.BOT_TAKEOVER,
            -> event.dedupKey.ifBlank { "bot:${event.botId}:${event.roomId}:${event.kind.name}" }
            NotificationEventKind.APP_UPDATE -> "app_update"
        }
        val hash = seed.hashCode() and 0x0FFFFFFF
        return 20000 + (hash % 50000)
    }
}
