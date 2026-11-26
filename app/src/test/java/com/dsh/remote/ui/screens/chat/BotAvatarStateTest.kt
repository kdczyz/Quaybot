package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertEquals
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
    }
}
