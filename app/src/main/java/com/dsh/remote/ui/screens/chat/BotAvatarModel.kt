package com.dsh.remote.ui.screens.chat

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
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

/** 校验 #rgb / #rrggbb；同时排除纯黑等无效"默认黑"值。 */
internal fun isValidHex(hex: String): Boolean =
    hex.trim().matches(Regex("^#([0-9a-fA-F]{3}|[0-9a-fA-F]{6})$"))

/** 本地形象偏好（持久化在 SharedPreferences，非敏感数据明文存储）。 */
internal data class BotAvatarPrefs(
    val avatarId: String = BotAvatarCatalog.DEFAULT_ID,
    /** 非空时优先生效，表示用户导入的自定义定义 JSON。 */
    val customJson: String = "",
    val color: String = BotAvatarCatalog.DEFAULT_COLOR,
    val eyeColor: String = BotAvatarCatalog.DEFAULT_EYE_COLOR,
    /** "flat" | "fluffy" */
    val material: String = "flat",
    /** 橡皮泥质感（左上高光 + 右下内阴影，参考 Image-bot clay.ts）。 */
    val clay: Boolean = false,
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

/** SharedPreferences 读写。prefs 名称固定，随应用卸载清除。 */
internal class BotAvatarStore(context: Context) {
    private val sp = context.applicationContext
        .getSharedPreferences("dsh_bot_avatar", Context.MODE_PRIVATE)

    fun load(): BotAvatarPrefs {
        val id = sp.getString("avatarId", BotAvatarCatalog.DEFAULT_ID) ?: BotAvatarCatalog.DEFAULT_ID
        val savedColor = sp.getString("color", BotAvatarCatalog.DEFAULT_COLOR) ?: BotAvatarCatalog.DEFAULT_COLOR
        val savedEye = sp.getString("eyeColor", BotAvatarCatalog.DEFAULT_EYE_COLOR) ?: BotAvatarCatalog.DEFAULT_EYE_COLOR
        return BotAvatarPrefs(
            // 迁移：旧版存过已删除的 neko/hermes 等 id，或颜色被写成纯黑导致"默认黑色"，统一回落默认值。
            avatarId = if (BotAvatarCatalog.byId.containsKey(id)) id else BotAvatarCatalog.DEFAULT_ID,
            customJson = sp.getString("customJson", "") ?: "",
            color = if (isValidHex(savedColor)) savedColor else BotAvatarCatalog.DEFAULT_COLOR,
            eyeColor = if (isValidHex(savedEye)) savedEye else BotAvatarCatalog.DEFAULT_EYE_COLOR,
            material = sp.getString("material", "flat") ?: "flat",
            clay = sp.getBoolean("clay", false),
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
            .putString("material", p.material)
            .putBoolean("clay", p.clay)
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
    fun setMaterial(m: String) = update { it.copy(material = m) }
    fun setClay(on: Boolean) = update { it.copy(clay = on) }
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
    return BotAvatarPrefs(
        avatarId = if (BotAvatarCatalog.byId.containsKey(n.avatarId)) n.avatarId else BotAvatarCatalog.DEFAULT_ID,
        customJson = n.customJson,
        color = n.color,
        eyeColor = n.eyeColor,
        material = n.material,
        clay = n.clay,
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
