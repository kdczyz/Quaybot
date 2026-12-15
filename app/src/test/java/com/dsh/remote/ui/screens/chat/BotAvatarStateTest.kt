package com.dsh.remote.ui.screens.chat

import com.dsh.remote.gateway.BotModeModels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bot 形象动作状态映射的单测：轨迹信号 → open-bot-avatar 状态。 */
class BotAvatarStateTest {

    @Test
    fun idle_when_nothing_happening() {
        assertEquals(AvatarState.IDLE, deriveAvatarState(BotAvatarSignals()))
    }

    @Test
    fun thinking_while_running_without_tools() {
        assertEquals(AvatarState.THINKING, deriveAvatarState(BotAvatarSignals(running = true)))
    }

    @Test
    fun working_when_tools_running() {
        assertEquals(
            AvatarState.WORKING,
            deriveAvatarState(BotAvatarSignals(running = true, working = true)),
        )
    }

    @Test
    fun blocked_when_waiting_for_user() {
        assertEquals(AvatarState.BLOCKED, deriveAvatarState(BotAvatarSignals(running = true, blocked = true)))
    }

    @Test
    fun error_maps_to_blocked() {
        assertEquals(AvatarState.BLOCKED, deriveAvatarState(BotAvatarSignals(error = true)))
    }

    @Test
    fun waiting_when_queued_or_connecting() {
        assertEquals(AvatarState.WAITING, deriveAvatarState(BotAvatarSignals(waiting = true)))
    }

    @Test
    fun blocked_overrides_working() {
        assertEquals(
            AvatarState.BLOCKED,
            deriveAvatarState(BotAvatarSignals(running = true, working = true, blocked = true)),
        )
    }

    @Test
    fun mood_happy_when_done() {
        assertEquals(AvatarMood.HAPPY, moodFor(AvatarState.DONE, BotAvatarSignals()))
    }

    @Test
    fun mood_neutral_when_blocked() {
        assertEquals(AvatarMood.NEUTRAL, moodFor(AvatarState.BLOCKED, BotAvatarSignals(blocked = true)))
    }

    @Test
    fun custom_json_validation() {
        val ok = """{"version":1,"id":"box","name":"Box","body":{"path":"M20 20 H80 V80 H20 Z"},"eyes":{"x":50,"y":46,"spacing":15,"scale":1}}"""
        assertEquals(null, validateCustomAvatarJson(ok))
        assertEquals("version 必须为 1", validateCustomAvatarJson("""{"version":2,"body":{"path":"M0 0"},"eyes":{}}"""))
        assertEquals("缺少 body 对象", validateCustomAvatarJson("""{"version":1,"eyes":{}}"""))
        assertEquals("不是合法的 JSON 对象", validateCustomAvatarJson("not json"))
        assertNotNull(validateCustomAvatarJson("""{"version":1,"body":{"path":"M0 0 <script>"},"eyes":{"x":50,"y":50,"spacing":16,"scale":1}}"""))
        assertNotNull(validateCustomAvatarJson("""{"version":1,"body":{"path":"M0 0 L10 10"},"eyes":{"x":50,"y":50,"spacing":50,"scale":1}}"""))
        assertNotNull(validateCustomAvatarJson("""{"version":1,"body":{"path":"M0 0 L10 10"},"eyes":{"x":50,"y":50,"spacing":16,"scale":2.5}}"""))
    }

    @Test
    fun remote_avatar_config_round_trips_with_local_prefs() {
        val remote = BotModeModels.BotAvatarConfig(
            avatarId = "star",
            customJson = "",
            color = "#2563EB",
            eyeColor = "#f8fafc",
            material = "fluffy",
            clay = true,
            yaw = 0.35f,
            pitch = -0.2f,
            orbit = true,
            badge = true,
            depth = 9.25f,
            followPointer = false,
        )
        val prefs = remote.toPrefs()
        assertEquals("shape-star", prefs.avatarId)
        assertEquals("#2563eb", prefs.color)
        assertEquals("#f8fafc", prefs.eyeColor)
        assertEquals("plush", prefs.material)
        assertTrue(prefs.clay)
        assertTrue(prefs.orbit)
        assertTrue(prefs.badge)
        assertEquals(0.35f, prefs.yaw, 0.0001f)
        assertEquals(-0.2f, prefs.pitch, 0.0001f)
        assertEquals(9.25f, prefs.depth, 0.01f)

        val back = prefs.toAvatarConfig()
        assertEquals("shape-star", back.avatarId)
        assertEquals("#2563eb", back.color)
        assertEquals(prefs.clay, back.clay)
        assertEquals(prefs.followPointer, back.followPointer)
    }

    @Test
    fun distinct_bots_resolve_independent_avatars_isolated_from_standard_mode() {
        val botA = BotModeModels.BotInfo(id = "bot_alpha", name = "Alpha", color = "#2563eb")
        val botB = BotModeModels.BotInfo(id = "bot_beta", name = "Beta", color = "#10b981")
        val botC = BotModeModels.BotInfo(
            id = "bot_gamma",
            name = "Gamma",
            color = "#ef4444",
            avatar = BotModeModels.BotAvatarConfig(avatarId = "neko", color = "#ef4444"),
        )
        val pA = botA.effectiveAvatarPrefs()
        val pB = botB.effectiveAvatarPrefs()
        val pC = botC.effectiveAvatarPrefs()

        // 确定性重复调用一致，且不同 BOT 各自独立形象
        assertEquals(pA, botA.effectiveAvatarPrefs())
        assertEquals("#2563eb", pA.color)
        assertEquals("#10b981", pB.color)
        assertEquals("neko", pC.avatarId)
        assertTrue(pA.color != pB.color)

        // 本地 per-bot 缓存生效且不干扰其他 BOT
        val customA = BotAvatarPrefs(avatarId = "spark", color = "#8b5cf6", eyeColor = "#f8fafc", clay = true)
        assertEquals("spark", botA.effectiveAvatarPrefs(localCached = customA).avatarId)
        assertEquals(pB, botB.effectiveAvatarPrefs(localCached = null))
    }

    @Test
    fun material_wire_encoding_is_compatible_with_legacy_gateway() {
        // 旧网关只认 flat/fluffy：黏土 -> flat+clay=true，毛绒 -> fluffy+clay=true，平面 -> flat+clay=false
        val clayWire = com.dsh.remote.gateway.BotModeClient.avatarToJson(
            BotAvatarPrefs(material = "clay", clay = true).toAvatarConfig(),
        )
        assertEquals("flat", clayWire["material"]?.toString()?.trim('"'))
        assertEquals("true", clayWire["clay"]?.toString())
        val clayBack = com.dsh.remote.gateway.BotModeClient.parseAvatar(clayWire)
        assertEquals("clay", clayBack?.material)
        assertEquals(true, clayBack?.clay)

        val plushWire = com.dsh.remote.gateway.BotModeClient.avatarToJson(
            BotAvatarPrefs(material = "plush", clay = true).toAvatarConfig(),
        )
        assertEquals("fluffy", plushWire["material"]?.toString()?.trim('"'))
        val plushBack = com.dsh.remote.gateway.BotModeClient.parseAvatar(plushWire)
        assertEquals("plush", plushBack?.material)

        val flatWire = com.dsh.remote.gateway.BotModeClient.avatarToJson(
            BotAvatarPrefs(material = "flat", clay = false).toAvatarConfig(),
        )
        assertEquals("flat", flatWire["material"]?.toString()?.trim('"'))
        assertEquals("false", flatWire["clay"]?.toString())
        val flatBack = com.dsh.remote.gateway.BotModeClient.parseAvatar(flatWire)
        assertEquals("flat", flatBack?.material)
    }
}
