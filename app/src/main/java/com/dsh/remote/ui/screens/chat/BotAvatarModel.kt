package com.dsh.remote.ui.screens.chat

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.dsh.remote.gateway.BotModeClient
import com.dsh.remote.gateway.BotModeModels
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.math.abs

/**
 * Bot 形象（open-bot-avatar）在本地的模型层。
 *
 * 数据来源：agent 回复轨迹（LiveSession 的 running / approvals / todos / runningCommands /
 * queuedItems 等实时投影）→ [BotAvatarSignals] → [deriveAvatarState] → open-bot-avatar 的
 * 六个动作状态（idle / thinking / working / waiting / blocked / done）。
 *
 * 形象定义完全来自开源项目 github.com/DominikScholz/open-bot-avatar，本地只做状态映射与偏好存储。
 */

/** open-bot-avatar 的动画状态（与上游 `AvatarState` 对齐，`key` 即 wire 值）。 */
internal enum class AvatarState(val key: String, val label: String) {
    IDLE("idle", "待命"),
    THINKING("thinking", "思考中"),
    WORKING("working", "执行中"),
    WAITING("waiting", "等待中"),
    BLOCKED("blocked", "等待确认"),
    DONE("done", "已完成"),
}

/** Image-bot（Avatar Forge）的 16 种表情（`key` 即上游 wire 值）。 */
internal enum class AvatarMood(val key: String) {
    NEUTRAL("neutral"),
    HAPPY("happy"),
    JOY("joy"),
    LOVE("love"),
    SURPRISED("surprised"),
    CURIOUS("curious"),
    SKEPTICAL("skeptical"),
    SLEEPY("sleepy"),
    BORED("bored"),
    SAD("sad"),
    ANGRY("angry"),
    FOCUSED("focused"),
    CONFUSED("confused"),
    SHY("shy"),
    SMUG("smug"),
}

/**
 * 驱动形象的「轨迹信号」：全部来自 agent 回复轨迹的实时状态，而非编造。
 * - [running]   会话正在跑（回复流 / 工具链未结束）
 * - [working]   有工具命令或待办正在执行（轨迹里的 TOOL / TODO）
 * - [blocked]   等待用户审批 / 回答（approvals / 未结算卡片）
 * - [waiting]   排队中或正在建连
 * - [error]     连接/运行异常
 */
data class BotAvatarSignals(
    val running: Boolean = false,
    val working: Boolean = false,
    val blocked: Boolean = false,
    val waiting: Boolean = false,
    val error: Boolean = false,
    /** 当前轨迹细节（正在执行的命令 / 待办），用于形象下胶囊的状态说明。 */
    val detail: String = "",
    /** detail 是否来自工具/命令调用（true 时胶囊显示「调用工具」）。 */
    val toolActive: Boolean = false,
)

/**
 * 轨迹信号 → 形象状态。DONE 属于「running 由真变假」的瞬时过渡，由 UI 层计时器补上，
 * 这里只算稳态。
 */
internal fun deriveAvatarState(s: BotAvatarSignals): AvatarState = when {
    s.error || s.blocked -> AvatarState.BLOCKED
    s.running && s.working -> AvatarState.WORKING
    s.running -> AvatarState.THINKING
    s.waiting -> AvatarState.WAITING
    else -> AvatarState.IDLE
}

/** 稳态是否应该显示为「开心」（完成 / 待命且无异常）。 */
internal fun moodFor(state: AvatarState, s: BotAvatarSignals): AvatarMood = when {
    state == AvatarState.DONE -> AvatarMood.HAPPY
    state == AvatarState.BLOCKED -> AvatarMood.NEUTRAL
    state == AvatarState.IDLE && !s.error -> AvatarMood.HAPPY
    else -> AvatarMood.NEUTRAL
}

/**
 * 材质归一化：对齐 Image-bot 的 Material = clay / plush / flat。
 * 兼容旧版本地存储里的 "fluffy"（毛绒）与中文别名；未知值回退 [fallback]。
 */
internal fun normalizeMaterial(raw: String?, fallback: String = "clay"): String =
    when (raw?.trim()?.lowercase()) {
        "clay", "黏土", "橡皮泥" -> "clay"
        "plush", "fluffy", "毛绒" -> "plush"
        "flat", "平面", "扁平" -> "flat"
        else -> fallback
    }

/** 校验 #rgb / #rrggbb；同时排除纯黑等无效"默认黑"值。 */
internal fun isValidHex(hex: String): Boolean =
    hex.trim().matches(Regex("^#([0-9a-fA-F]{3}|[0-9a-fA-F]{6})$"))

/** 本地形象偏好（持久化在 SharedPreferences，非敏感数据明文存储）。 */
data class BotAvatarPrefs(
    val avatarId: String = BotAvatarCatalog.DEFAULT_ID,
    /** 非空时优先生效，表示用户导入的自定义定义 JSON。 */
    val customJson: String = "",
    val color: String = BotAvatarCatalog.DEFAULT_COLOR,
    val eyeColor: String = BotAvatarCatalog.DEFAULT_EYE_COLOR,
    /** Image-bot 材质："clay"（黏土）| "flat"（平面）| "plush"（毛绒）。 */
    val material: String = "clay",
    /** 旧契约兼容字段：等价于 material != "flat"（黏土/毛绒都为 true）。 */
    val clay: Boolean = true,
    /** 手动 3D 转动：绕 Y 轴（弧度）。 */
    val yaw: Float = 0f,
    /** 手动 3D 转动：绕 X 轴（弧度）。 */
    val pitch: Float = 0f,
    /** 轨道粒子（Grok 引擎 effects.ts）。 */
    val orbit: Boolean = false,
    /** 通知角标（红/蓝点）。 */
    val badge: Boolean = false,
    val depth: Float = 6f,
    val followPointer: Boolean = true,
) {
    /** 实际渲染用的定义 JSON：自定义优先，否则取内置画廊。 */
    val definitionJson: String
        get() = customJson.ifBlank {
            BotAvatarCatalog.byId[avatarId]?.json ?: BotAvatarCatalog.default().json
        }

    val displayName: String
        get() = if (customJson.isNotBlank()) "自定义形象" else BotAvatarCatalog.nameOf(avatarId)

    val isCustom: Boolean get() = customJson.isNotBlank()
}

/**
 * 顶部悬浮 Bot 形象的显示档位。
 * - [OFF]   无：隐藏悬浮形象本体（保留一枚设置入口胶囊，方便调回其它档位）
 * - [SMALL] 小：基准尺寸，约为原卡片头像的 2/3（56dp）
 * - [MEDIUM]中：1.5 倍（84dp）
 * - [LARGE] 大：2 倍（112dp）
 *
 * 该偏好与形象外观（avatarId/颜色等）彼此独立，单独存于 SharedPreferences，
 * 普通模式与 BOT 模式共用同一个全局档位（切换模式不重置）。
 */
enum class BotAvatarSizeLevel(val key: String, val label: String, val scale: Float) {
    OFF("off", "无", 0f),
    SMALL("small", "小", 1f),
    MEDIUM("medium", "中", 1.5f),
    LARGE("large", "大", 2f),
    ;

    companion object {
        fun fromKey(key: String?): BotAvatarSizeLevel =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: SMALL
    }
}

/** 基准悬浮形象尺寸（小档）；中=1.5 倍，大=2 倍。 */
private val BotAvatarBaseSizeDp = 56f

/** 档位 -> 悬浮形象物理尺寸（dp）。无档返回 0。 */
fun BotAvatarSizeLevel.sizeDp(): Float = BotAvatarBaseSizeDp * scale

/** 档位 -> 形象附加的轨迹胶囊预留高度（dp）：形象越大，胶囊整体下移越多。 */
private val BotAvatarCapsuleGapDp = 32f

/** 档位 -> 整个形象模块占用的高度（dp），用于消息列表顶部内边距计算，避免遮挡首条消息。
 *  无档返回 0；小档维持历史 88dp（56 + 32），中/大随形象增大。 */
fun BotAvatarSizeLevel.moduleReservedHeightDp(): Float =
    if (this == BotAvatarSizeLevel.OFF) 0f else sizeDp() + BotAvatarCapsuleGapDp

/** 顶部悬浮形象档位的持久化（SharedPreferences `dsh_bot_avatar_size`）。 */
class BotAvatarSizeStore(context: Context) {
    private val sp = context.applicationContext
        .getSharedPreferences("dsh_bot_avatar_size", Context.MODE_PRIVATE)

    fun load(): BotAvatarSizeLevel = BotAvatarSizeLevel.fromKey(sp.getString("level", BotAvatarSizeLevel.SMALL.key))

    fun save(level: BotAvatarSizeLevel) {
        sp.edit().putString("level", level.key).apply()
    }
}

/** 可观察的档位持有者：改值即落盘，所有读取方自动重组。 */
@Stable
class BotAvatarSizeState internal constructor(
    private val store: BotAvatarSizeStore,
    initial: BotAvatarSizeLevel,
) {
    var level by mutableStateOf(initial)
        private set

    fun set(level: BotAvatarSizeLevel) {
        if (level == this.level) return
        this.level = level
        store.save(level)
    }
}

@Composable
fun rememberBotAvatarSizeState(): BotAvatarSizeState {
    val ctx = LocalContext.current
    val store = remember(ctx) { BotAvatarSizeStore(ctx) }
    return remember(store) { BotAvatarSizeState(store, store.load()) }
}

/** 悬浮档位状态的 CompositionLocal：由 GatewayApp 提供，模块/布局/面板可共享同一实例。 */
val LocalBotAvatarSizeState = staticCompositionLocalOf<BotAvatarSizeState?> { null }

/** 把档位状态提供给整棵子树。 */
@Composable
fun ProvideBotAvatarSize(state: BotAvatarSizeState, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalBotAvatarSizeState provides state) { content() }
}

/** SharedPreferences 读写。prefs 名称固定，随应用卸载清除。 */
internal class BotAvatarStore(context: Context) {
    private val sp = context.applicationContext
        .getSharedPreferences("dsh_bot_avatar", Context.MODE_PRIVATE)

    fun load(): BotAvatarPrefs {
        val id = sp.getString("avatarId", BotAvatarCatalog.DEFAULT_ID) ?: BotAvatarCatalog.DEFAULT_ID
        val savedColor = sp.getString("color", BotAvatarCatalog.DEFAULT_COLOR) ?: BotAvatarCatalog.DEFAULT_COLOR
        val savedEye = sp.getString("eyeColor", BotAvatarCatalog.DEFAULT_EYE_COLOR) ?: BotAvatarCatalog.DEFAULT_EYE_COLOR
        // 迁移旧偏好：旧 UI 用独立 clay 开关控制黏土，material 只有 flat/fluffy。
        // 旧数据里 clay=true 时实际显示的是黏土，因此优先保留这个可见结果。
        val savedMaterial = sp.getString("material", null)
        val savedClay = sp.getBoolean("clay", false)
        val material = when {
            normalizeMaterial(savedMaterial, "") == "plush" -> "plush"
            savedClay -> "clay"
            else -> normalizeMaterial(savedMaterial, "clay")
        }
        return BotAvatarPrefs(
            // 迁移：旧版存过已删除的 neko/hermes 等 id，或颜色被写成纯黑导致"默认黑色"，统一回落默认值。
            avatarId = if (BotAvatarCatalog.byId.containsKey(id)) id else BotAvatarCatalog.DEFAULT_ID,
            customJson = sp.getString("customJson", "") ?: "",
            color = if (isValidHex(savedColor)) savedColor else BotAvatarCatalog.DEFAULT_COLOR,
            eyeColor = if (isValidHex(savedEye)) savedEye else BotAvatarCatalog.DEFAULT_EYE_COLOR,
            material = material,
            clay = material != "flat",
            yaw = sp.getFloat("yaw", 0f),
            pitch = sp.getFloat("pitch", 0f),
            orbit = sp.getBoolean("orbit", false),
            badge = sp.getBoolean("badge", false),
            depth = sp.getFloat("depth", 6f),
            followPointer = sp.getBoolean("followPointer", true),
        )
    }

    fun save(p: BotAvatarPrefs) {
        sp.edit()
            .putString("avatarId", p.avatarId)
            .putString("customJson", p.customJson)
            .putString("color", p.color)
            .putString("eyeColor", p.eyeColor)
            .putString("material", normalizeMaterial(p.material, if (p.clay) "clay" else "flat"))
            .putBoolean("clay", normalizeMaterial(p.material, if (p.clay) "clay" else "flat") != "flat")
            .putFloat("yaw", p.yaw)
            .putFloat("pitch", p.pitch)
            .putBoolean("orbit", p.orbit)
            .putBoolean("badge", p.badge)
            .putFloat("depth", p.depth)
            .putBoolean("followPointer", p.followPointer)
            .apply()
    }
}

/** 可观察的形象偏好持有者：改值即落盘，所有读取方自动重组。 */
@Stable
internal class BotAvatarPrefsState internal constructor(
    private val store: BotAvatarStore,
    initial: BotAvatarPrefs,
) {
    var prefs by mutableStateOf(initial)
        private set

    fun update(transform: (BotAvatarPrefs) -> BotAvatarPrefs) {
        val next = transform(prefs)
        if (next == prefs) return
        prefs = next
        store.save(next)
    }

    fun selectAvatar(id: String) = update { it.copy(avatarId = id, customJson = "") }
    fun setCustomJson(json: String) = update { it.copy(customJson = json) }
    fun setColor(hex: String) = update { it.copy(color = hex) }
    fun setEyeColor(hex: String) = update { it.copy(eyeColor = hex) }
    fun setMaterial(m: String) {
        val material = normalizeMaterial(m, "clay")
        update { it.copy(material = material, clay = material != "flat") }
    }
    fun setClay(on: Boolean) = setMaterial(if (on) "clay" else "flat")
    fun setOrbit(on: Boolean) = update { it.copy(orbit = on) }
    fun setBadge(on: Boolean) = update { it.copy(badge = on) }
    fun setView(yaw: Float, pitch: Float) = update {
        it.copy(yaw = yaw.coerceIn(-0.9f, 0.9f), pitch = pitch.coerceIn(-0.6f, 0.6f))
    }
    fun setDepth(d: Float) = update { it.copy(depth = d.coerceIn(0f, 14f)) }
    fun setFollowPointer(on: Boolean) = update { it.copy(followPointer = on) }
    fun reset() = update { BotAvatarPrefs() }
}

@Composable
internal fun rememberBotAvatarPrefsState(): BotAvatarPrefsState {
    val ctx = LocalContext.current
    val store = remember(ctx) { BotAvatarStore(ctx) }
    return remember(store) { BotAvatarPrefsState(store, store.load()) }
}

/** 远端 12 字段形象契约 -> 本地渲染模型 [BotAvatarPrefs]。 */
internal fun BotModeModels.BotAvatarConfig.toPrefs(): BotAvatarPrefs {
    val n = BotModeClient.normalizeAvatar(this)
    val material = normalizeMaterial(n.material, if (n.clay) "clay" else "flat")
    return BotAvatarPrefs(
        avatarId = if (BotAvatarCatalog.byId.containsKey(n.avatarId)) n.avatarId else BotAvatarCatalog.DEFAULT_ID,
        customJson = n.customJson,
        color = n.color,
        eyeColor = n.eyeColor,
        material = material,
        clay = material != "flat",
        yaw = n.yaw,
        pitch = n.pitch,
        orbit = n.orbit,
        badge = n.badge,
        depth = n.depth,
        followPointer = n.followPointer,
    )
}

/** 本地渲染模型 [BotAvatarPrefs] -> 远端 12 字段形象契约。 */
internal fun BotAvatarPrefs.toAvatarConfig(): BotModeModels.BotAvatarConfig =
    BotModeClient.normalizeAvatar(
        BotModeModels.BotAvatarConfig(
            avatarId = avatarId,
            customJson = customJson,
            color = color,
            eyeColor = eyeColor,
            material = material,
            clay = clay,
            yaw = yaw,
            pitch = pitch,
            orbit = orbit,
            badge = badge,
            depth = depth,
            followPointer = followPointer,
        ),
    )

/**
 * 不同 BOT 各自的独立形象本地缓存（SharedPreferences `"dsh_per_bot_avatars"`），
 * 与普通模式的 `"dsh_bot_avatar"` 完全物理隔离：
 * - 普通模式单独使用 `BotAvatarStore("dsh_bot_avatar")`
 * - BOT 模式下每个 `botId` 独立存取，服务端下发 `bot.avatar` 时优先以服务端为准并同步刷新缓存
 */
internal class PerBotAvatarStore(context: Context) {
    private val sp = context.applicationContext
        .getSharedPreferences("dsh_per_bot_avatars", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun load(botId: String): BotAvatarPrefs? {
        if (botId.isBlank()) return null
        val raw = sp.getString("bot_$botId", null)?.takeIf { it.isNotBlank() } ?: return null
        val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        return BotModeClient.parseAvatar(obj)?.toPrefs()
    }

    fun save(botId: String, prefs: BotAvatarPrefs) {
        if (botId.isBlank()) return
        val encoded = BotModeClient.avatarToJson(prefs.toAvatarConfig()).toString()
        sp.edit().putString("bot_$botId", encoded).apply()
    }

    fun remove(botId: String) {
        if (botId.isBlank()) return
        sp.edit().remove("bot_$botId").apply()
    }
}

/** 根据 botId 确定性生成差异化兜底形象（保证不同 BOT 即使在旧网关未返回 avatar 时也各有独立形象）。 */
internal fun deterministicFallbackAvatar(botId: String, colorHex: String): BotAvatarPrefs {
    val items = BotAvatarCatalog.items
    var h = 2166136261L
    for (ch in botId) {
        h = (h xor ch.code.toLong()) * 16777619L
    }
    val idx = abs((h % items.size).toInt()) % items.size
    val pickedId = items[idx].id
    val normColor = BotModeClient.normalizeHexColor(colorHex, PALETTES[idx % PALETTES.size].base)
    return BotAvatarPrefs(
        avatarId = pickedId,
        color = normColor,
        eyeColor = BotModeClient.autoEyeColorFor(normColor),
        material = "clay",
        clay = true,
    )
}

/** 读取单个 Bot 的有效形象：优先使用服务端下发的 12 字段 `avatar`，其次本地该 botId 独立缓存，最后按 botId 确定性差异化兜底。 */
internal fun BotModeModels.BotInfo.effectiveAvatarPrefs(
    localCached: BotAvatarPrefs? = null,
): BotAvatarPrefs {
    avatar?.let { return it.toPrefs() }
    if (localCached != null) return localCached
    return deterministicFallbackAvatar(id, color)
}

/** 读取群聊成员的有效形象：优先使用成员携带的 12 字段 `avatar`，其次本地该 botId 独立缓存，最后按 member.id 确定性差异化兜底。 */
internal fun BotModeModels.BotRoomMember.effectiveAvatarPrefs(
    localCached: BotAvatarPrefs? = null,
): BotAvatarPrefs {
    avatar?.let { return it.toPrefs() }
    if (localCached != null) return localCached
    return deterministicFallbackAvatar(id, color)
}

// ---- 群聊 / 单聊「XXbot 正在干嘛」：统一由顶部 BOT 形象下方气泡承载 ----

/**
 * 群聊当前发言成员：先按 [BotModeModels.BotRoomInfo.currentSpeakerId] 找，
 * 再按 [BotModeModels.BotRoomInfo.speakingBotIds] 里第一个还在名单中的成员找，最后退化为首位成员。
 */
internal fun BotModeModels.BotRoomInfo.speakerMember(): BotModeModels.BotRoomMember? =
    members.firstOrNull { it.id == currentSpeakerId }
        ?: speakingBotIds.firstNotNullOfOrNull { sid -> members.firstOrNull { it.id == sid } }
        ?: members.firstOrNull()

/** 群聊当前发言 BOT 的全局档案（成员快照缺头像 / 改过名时用它兜底）。 */
internal fun BotModeModels.BotRoomInfo.speakerBotOrNull(
    bots: List<BotModeModels.BotInfo>,
): BotModeModels.BotInfo? =
    bots.firstOrNull { it.id == currentSpeakerId }
        ?: speakerMember()?.let { m -> bots.firstOrNull { it.id == m.id } }

/**
 * 群聊状态 → 顶部形象下方气泡文案。
 * 刻意带上 BOT 名字（「小白 正在思考…」），不再用「群内 BOT 正在协作讨论」这类看不出是谁的说法。
 */
internal fun BotModeModels.BotRoomInfo.activityText(speakerName: String?): String? = when {
    running && !speakerName.isNullOrBlank() -> "$speakerName 正在思考…"
    running -> "群内 BOT 正在讨论…"
    needsYou -> "等待你确认…"
    status == "paused" || status == "stalled" || status == "capped" -> "讨论已暂停…"
    else -> null
}

/** 单聊 BOT 自身状态 → 气泡文案（本地 DSH 轨迹没在跑时补上带名字的状态）。 */
internal fun BotModeModels.BotInfo.activityText(): String? = when {
    running -> "$name 正在思考…"
    queued > 0 -> "$name 排队 $queued 条…"
    else -> null
}

/** 群聊的运行状态投影成形象信号：发言中=思考，多 BOT 同时发言=执行中，需要你=阻塞，暂停=等待。 */
internal fun BotModeModels.BotRoomInfo.avatarSignals(): BotAvatarSignals = BotAvatarSignals(
    running = running,
    working = speakingBotIds.size > 1,
    blocked = needsYou,
    waiting = !running && (status == "paused" || status == "stalled" || status == "capped"),
)

/**
 * 群聊里一条 BOT 消息的作者信息（名字 + 形象 + 角色）。
 * 解析顺序：消息自带 avatar（如有）→ 房间成员快照（含 12 字段 avatar）→ 全局 BOT 名单
 * （成员缺头像或改过名时兜底）→ 消息自带 botName/color → 按 botId 确定性生成独立形象。
 * 保证每条 BOT 回复都能显示头像和名字，不会退化成纯字母圆点。
 */
/**
 * 按正文里被 @ 的名字解析 bot 形象：先匹配全局 BOT 名单（名字 / id），再匹配群成员快照，
 * 命中返回其形象偏好用于 @胶囊里内嵌头像；未命中返回 null（胶囊只显示 @名字）。
 */
internal fun resolveMentionAvatarPrefs(
    name: String,
    bots: List<BotModeModels.BotInfo>,
    room: BotModeModels.BotRoomInfo?,
): BotAvatarPrefs? {
    val key = name.trim()
    if (key.isEmpty()) return null
    val bot = bots.firstOrNull { it.name.equals(key, ignoreCase = true) || it.id.equals(key, ignoreCase = true) }
    if (bot != null) return bot.effectiveAvatarPrefs()
    val member = room?.members?.firstOrNull {
        it.name.equals(key, ignoreCase = true) || it.id.equals(key, ignoreCase = true)
    }
    return member?.effectiveAvatarPrefs()
}

internal data class RoomMessageAuthor(
    val name: String,
    val prefs: BotAvatarPrefs,
    val role: String,
)

internal fun resolveRoomMessageAuthor(
    msg: BotModeModels.BotRoomMessage,
    room: BotModeModels.BotRoomInfo,
    bots: List<BotModeModels.BotInfo>,
): RoomMessageAuthor {
    val member = room.members.firstOrNull { it.id == msg.botId }
    val bot = bots.firstOrNull { it.id == msg.botId }
    val name = member?.name?.takeIf { it.isNotBlank() }
        ?: bot?.name?.takeIf { it.isNotBlank() }
        ?: msg.botName.takeIf { it.isNotBlank() }
        ?: msg.botId.takeIf { it.isNotBlank() }
        ?: "BOT"
    // 优先级：消息自带 avatar（网关逐条下发最贴近当下）→ 成员快照 → 全局 BOT 名单 → botId 确定性兜底
    val prefs = msg.avatar?.toPrefs()
        ?: member?.effectiveAvatarPrefs()
        ?: bot?.effectiveAvatarPrefs()
        ?: deterministicFallbackAvatar(msg.botId.ifBlank { name }, msg.color)
    return RoomMessageAuthor(name = name, prefs = prefs, role = bot?.role.orEmpty())
}

/**
 * 群聊成员补全：网关只给 `memberIds`（或干脆不给 `members`）时，
 * 用全局 BOT 名单 + 本地按 botId 独立缓存补齐名字 / 角色 / 形象，
 * 保证消息列表里的每条 BOT 回复都能拿到头像和名字。
 */
internal fun BotModeModels.BotRoomInfo.enrichMembers(
    bots: List<BotModeModels.BotInfo>,
    cachedPrefs: (String) -> BotAvatarPrefs? = { null },
): BotModeModels.BotRoomInfo {
    val botById = bots.associateBy { it.id }
    val merged = LinkedHashMap<String, BotModeModels.BotRoomMember>()

    fun avatarFor(member: BotModeModels.BotRoomMember?, bot: BotModeModels.BotInfo?, id: String) =
        member?.avatar ?: bot?.avatar ?: cachedPrefs(id)?.toAvatarConfig()

    for (m in members) {
        if (m.id.isBlank()) continue
        val bot = botById[m.id]
        val avatar = avatarFor(m, bot, m.id)
        merged[m.id] = m.copy(
            name = m.name.takeIf { it.isNotBlank() && it != m.id }
                ?: bot?.name?.takeIf { it.isNotBlank() }
                ?: m.name.ifBlank { m.id },
            role = m.role.ifBlank { bot?.role.orEmpty() },
            color = avatar?.color?.takeIf { it.isNotBlank() } ?: m.color,
            avatar = avatar,
        )
    }

    val ids = (
        (if (memberIds.isNotEmpty()) memberIds else members.map { it.id }) +
            transcript.mapNotNull { msg -> msg.botId.takeIf { it.isNotBlank() } }
        ).distinct()
    for (id in ids) {
        if (id.isBlank() || merged.containsKey(id)) continue
        val bot = botById[id]
        val avatar = avatarFor(null, bot, id)
        merged[id] = BotModeModels.BotRoomMember(
            id = id,
            name = bot?.name?.takeIf { it.isNotBlank() } ?: id,
            role = bot?.role.orEmpty(),
            color = avatar?.color?.takeIf { it.isNotBlank() }
                ?: bot?.color?.takeIf { it.isNotBlank() }
                ?: "#4d6bfe",
            avatar = avatar,
        )
    }

    return copy(
        members = merged.values.toList(),
        memberIds = if (memberIds.isNotEmpty()) memberIds else ids,
    )
}

// ---- 群头像堆叠（最多 4 个 BOT 形象） ----

/** 群头像堆叠最多显示的 BOT 数量。 */
internal const val MAX_GROUP_STACK_AVATARS = 4

/** 群内单个成员的展示信息（供侧边栏群头像与群聊顶部悬浮堆叠形象共用）。 */
internal data class RoomMemberAvatar(
    val id: String,
    val name: String,
    val prefs: BotAvatarPrefs,
    val isSpeaking: Boolean = false,
)

/**
 * 群头像堆叠槽位（归一化到 [0f, 1f] 正方形容器坐标）：
 * - [centerX] / [centerY]：子形象中心点比例
 * - [sizeFraction]：子形象边长占容器边长的比例
 * - [zIndex]：堆叠层级（越大越靠前）
 */
internal data class GroupAvatarSlot(
    val centerX: Float,
    val centerY: Float,
    val sizeFraction: Float,
    val zIndex: Float,
)

/**
 * 按群内展示人数（0~4，超过 4 按 4 截断）计算每个子 BOT 形象在正方形容器中的堆叠布局。
 * 所有子形象边界均严格落在 [0, 1] 内且眼睛区域不互相遮挡。
 */
internal fun computeGroupAvatarSlots(count: Int): List<GroupAvatarSlot> = when {
    count <= 0 -> emptyList()
    count == 1 -> listOf(
        GroupAvatarSlot(centerX = 0.50f, centerY = 0.50f, sizeFraction = 1.00f, zIndex = 0f),
    )
    count == 2 -> listOf(
        GroupAvatarSlot(centerX = 0.34f, centerY = 0.38f, sizeFraction = 0.68f, zIndex = 0f),
        GroupAvatarSlot(centerX = 0.66f, centerY = 0.62f, sizeFraction = 0.68f, zIndex = 1f),
    )
    count == 3 -> listOf(
        GroupAvatarSlot(centerX = 0.50f, centerY = 0.30f, sizeFraction = 0.60f, zIndex = 0f),
        GroupAvatarSlot(centerX = 0.30f, centerY = 0.66f, sizeFraction = 0.60f, zIndex = 1f),
        GroupAvatarSlot(centerX = 0.70f, centerY = 0.66f, sizeFraction = 0.60f, zIndex = 2f),
    )
    else -> listOf(
        GroupAvatarSlot(centerX = 0.31f, centerY = 0.31f, sizeFraction = 0.58f, zIndex = 0f),
        GroupAvatarSlot(centerX = 0.69f, centerY = 0.31f, sizeFraction = 0.58f, zIndex = 1f),
        GroupAvatarSlot(centerX = 0.31f, centerY = 0.69f, sizeFraction = 0.58f, zIndex = 2f),
        GroupAvatarSlot(centerX = 0.69f, centerY = 0.69f, sizeFraction = 0.58f, zIndex = 3f),
    )
}

/**
 * 解析群内用于堆叠头像的成员形象列表（最多 [maxCount] 个，默认 4 个）。
 * - 优先读取全局 BOT 名单中最新的形象配置，其次成员快照，最后按 botId 确定性兜底；
 * - [prioritizeSpeaker] 为 true（群聊顶部悬浮形象）且成员数超过上限时，若当前发言 BOT 未在前 [maxCount] 位，
 *   会替换最后一位以确保正在发言的 BOT 始终可见。
 */
internal fun BotModeModels.BotRoomInfo.resolveGroupAvatars(
    bots: List<BotModeModels.BotInfo>,
    maxCount: Int = MAX_GROUP_STACK_AVATARS,
    prioritizeSpeaker: Boolean = false,
): List<RoomMemberAvatar> {
    val limit = maxCount.coerceAtLeast(0)
    if (limit == 0) return emptyList()

    val orderedIds = (if (memberIds.isNotEmpty()) memberIds else members.map { it.id })
        .filter { it.isNotBlank() }
        .distinct()
    if (orderedIds.isEmpty()) return emptyList()

    val memberById = members.associateBy { it.id }
    val botById = bots.associateBy { it.id }
    val speakingSet = if (running) {
        buildSet {
            if (currentSpeakerId.isNotBlank()) add(currentSpeakerId)
            speakingBotIds.filter { it.isNotBlank() }.forEach { add(it) }
        }
    } else {
        emptySet()
    }

    val allResolved = orderedIds.map { id ->
        val member = memberById[id]
        val bot = botById[id]
        val prefs = bot?.avatar?.toPrefs()
            ?: member?.avatar?.toPrefs()
            ?: bot?.effectiveAvatarPrefs()
            ?: member?.effectiveAvatarPrefs()
            ?: deterministicFallbackAvatar(id, color)
        val name = bot?.name?.takeIf { it.isNotBlank() }
            ?: member?.name?.takeIf { it.isNotBlank() }
            ?: id
        RoomMemberAvatar(
            id = id,
            name = name,
            prefs = prefs,
            isSpeaking = id in speakingSet,
        )
    }

    if (allResolved.size <= limit) return allResolved

    val head = allResolved.take(limit).toMutableList()
    if (prioritizeSpeaker) {
        val activeSpeakerId = currentSpeakerId.takeIf { it.isNotBlank() }
            ?: speakingBotIds.firstOrNull { it.isNotBlank() }
        if (activeSpeakerId != null && head.none { it.id == activeSpeakerId }) {
            val speakerItem = allResolved.firstOrNull { it.id == activeSpeakerId }
            if (speakerItem != null) {
                head[head.lastIndex] = speakerItem
            }
        }
    }
    return head
}
