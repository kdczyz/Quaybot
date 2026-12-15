package com.dsh.remote.ui.screens.chat

import com.dsh.remote.gateway.BotModeModels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 群聊 / 单聊「XXbot 正在干嘛」文案与形象信号的单测。
 * 这些文案由顶部 BOT 形象下方的气泡承载，不依赖本地 DSH 轨迹。
 */
class RoomActivityTextTest {

    private fun member(id: String, name: String) = BotModeModels.BotRoomMember(id = id, name = name)

    private fun room(
        members: List<BotModeModels.BotRoomMember> = listOf(member("b1", "小白bot"), member("b2", "阿蓝bot")),
        currentSpeakerId: String = "b1",
        speakingBotIds: List<String> = emptyList(),
        running: Boolean = false,
        needsYou: Boolean = false,
        status: String = "idle",
    ) = BotModeModels.BotRoomInfo(
        id = "room-1",
        name = "测试群",
        memberIds = members.map { it.id },
        members = members,
        currentSpeakerId = currentSpeakerId,
        speakingBotIds = speakingBotIds,
        running = running,
        needsYou = needsYou,
        status = status,
    )

    @Test
    fun speaker_member_prefers_current_speaker() {
        assertEquals("b2", room(currentSpeakerId = "b2").speakerMember()?.id)
    }

    @Test
    fun speaker_member_falls_back_to_speaking_ids_then_first() {
        assertEquals("b2", room(currentSpeakerId = "", speakingBotIds = listOf("b2")).speakerMember()?.id)
        assertEquals("b1", room(currentSpeakerId = "", members = listOf(member("b1", "小白bot"))).speakerMember()?.id)
        assertNull(room(members = emptyList(), currentSpeakerId = "").speakerMember())
    }

    @Test
    fun speaker_bot_resolves_from_registry_even_without_member_snapshot() {
        val bots = listOf(
            BotModeModels.BotInfo(id = "b1", name = "小白bot"),
            BotModeModels.BotInfo(id = "b2", name = "阿蓝bot 改名"),
        )
        // 成员快照为空，也能按 currentSpeakerId 找到全局 BOT
        assertEquals("b2", room(members = emptyList(), currentSpeakerId = "b2").speakerBotOrNull(bots)?.id)
        // 成员快照里是旧名字时，优先用全局名单（改名后仍然正确）
        assertEquals("阿蓝bot 改名", room(currentSpeakerId = "b2").speakerBotOrNull(bots)?.name)
        assertNull(room(members = emptyList(), currentSpeakerId = "").speakerBotOrNull(emptyList()))
    }

    @Test
    fun room_activity_text_carries_speaker_name() {
        assertEquals("小白bot 正在思考…", room(running = true).activityText("小白bot"))
    }

    @Test
    fun room_activity_text_without_speaker_name_stays_generic() {
        assertEquals("群内 BOT 正在讨论…", room(running = true).activityText(null))
        assertEquals("群内 BOT 正在讨论…", room(running = true).activityText("   "))
    }

    @Test
    fun room_activity_text_covers_need_you_and_paused() {
        assertEquals("等待你确认…", room(needsYou = true).activityText("小白bot"))
        assertEquals("讨论已暂停…", room(status = "paused").activityText(null))
        assertEquals("讨论已暂停…", room(status = "capped").activityText(null))
        assertNull(room().activityText("小白bot"))
    }

    @Test
    fun bot_activity_text_uses_bot_name() {
        assertEquals("小白bot 正在思考…", BotModeModels.BotInfo(id = "b1", name = "小白bot", running = true).activityText())
        assertEquals("小白bot 排队 2 条…", BotModeModels.BotInfo(id = "b1", name = "小白bot", queued = 2).activityText())
        assertNull(BotModeModels.BotInfo(id = "b1", name = "小白bot").activityText())
    }


    @Test
    fun enrich_members_builds_members_from_bot_registry_when_gateway_only_sends_ids() {
        val bots = listOf(
            BotModeModels.BotInfo(
                id = "b1",
                name = "小白bot",
                role = "研究员",
                color = "#123456",
                avatar = BotModeModels.BotAvatarConfig(avatarId = "guardian", color = "#123456"),
            ),
            BotModeModels.BotInfo(id = "b2", name = "阿蓝bot"),
        )
        val enriched = BotModeModels.BotRoomInfo(
            id = "room-1",
            name = "测试群",
            memberIds = listOf("b1", "b2"),
            members = emptyList(),
            transcript = listOf(
                BotModeModels.BotRoomMessage(id = "m1", kind = "bot", botId = "b2", text = "hi"),
            ),
        ).enrichMembers(bots)
        assertEquals(listOf("b1", "b2"), enriched.members.map { it.id })
        assertEquals("小白bot", enriched.members[0].name)
        assertEquals("研究员", enriched.members[0].role)
        assertEquals("guardian", enriched.members[0].avatar?.avatarId)
        assertEquals("阿蓝bot", enriched.members[1].name)
    }

    @Test
    fun enrich_members_fills_blank_names_and_avatars_but_keeps_existing_ones() {
        val bots = listOf(
            BotModeModels.BotInfo(id = "b1", name = "名单名字", role = "架构", color = "#4d6bfe"),
            BotModeModels.BotInfo(id = "b2", name = "另一个名字"),
        )
        val memberAvatar = BotModeModels.BotAvatarConfig(avatarId = "neko", color = "#111111")
        val enriched = BotModeModels.BotRoomInfo(
            id = "room-1",
            name = "测试群",
            memberIds = listOf("b1", "b2"),
            members = listOf(
                BotModeModels.BotRoomMember(id = "b1", name = "b1", avatar = memberAvatar),
                BotModeModels.BotRoomMember(id = "b2", name = "保留名字", role = "UI"),
            ),
        ).enrichMembers(bots)
        assertEquals("名单名字", enriched.members[0].name)
        assertEquals("架构", enriched.members[0].role)
        assertEquals("neko", enriched.members[0].avatar?.avatarId)
        assertEquals("保留名字", enriched.members[1].name)
        assertEquals("UI", enriched.members[1].role)
    }

    @Test
    fun enrich_members_uses_local_cached_avatar_when_registry_has_none() {
        val cached = BotAvatarPrefs(avatarId = "spark", color = "#abcdef")
        val enriched = BotModeModels.BotRoomInfo(
            id = "room-1",
            name = "测试群",
            memberIds = listOf("b1"),
        ).enrichMembers(emptyList()) { id -> if (id == "b1") cached else null }
        assertEquals("spark", enriched.members[0].avatar?.avatarId)
        assertEquals("#abcdef", enriched.members[0].avatar?.color)
    }

    @Test
    fun room_message_author_prefers_member_avatar_and_name() {
        val avatar = BotModeModels.BotAvatarConfig(avatarId = "guardian", color = "#123456")
        val author = resolveRoomMessageAuthor(
            msg = BotModeModels.BotRoomMessage(id = "m1", kind = "bot", botId = "b1", botName = "旧名字"),
            room = room(members = listOf(BotModeModels.BotRoomMember(id = "b1", name = "小白bot", avatar = avatar))),
            bots = listOf(BotModeModels.BotInfo(id = "b1", name = "名单名字", role = "研究员")),
        )
        assertEquals("小白bot", author.name)
        assertEquals("guardian", author.prefs.avatarId)
        assertEquals("#123456", author.prefs.color)
        assertEquals("研究员", author.role)
    }

    @Test
    fun room_message_author_falls_back_to_bot_registry() {
        val avatar = BotModeModels.BotAvatarConfig(avatarId = "ghost", color = "#654321")
        val author = resolveRoomMessageAuthor(
            msg = BotModeModels.BotRoomMessage(id = "m1", kind = "bot", botId = "b2", botName = "", color = "#4d6bfe"),
            room = room(members = emptyList()),
            bots = listOf(BotModeModels.BotInfo(id = "b2", name = "阿蓝bot", role = "架构师", avatar = avatar)),
        )
        assertEquals("阿蓝bot", author.name)
        assertEquals("ghost", author.prefs.avatarId)
        assertEquals("#654321", author.prefs.color)
        assertEquals("架构师", author.role)
    }

    @Test
    fun room_message_author_never_degrades_to_letter_badge() {
        val author = resolveRoomMessageAuthor(
            msg = BotModeModels.BotRoomMessage(id = "m1", kind = "bot", botId = "b3", botName = "系统播报", color = "#d97706"),
            room = room(members = emptyList()),
            bots = emptyList(),
        )
        assertEquals("系统播报", author.name)
        assertTrue(author.prefs.avatarId.isNotBlank())
        assertTrue(author.prefs.definitionJson.isNotBlank())
    }

    @Test
    fun room_message_author_name_defaults_to_bot() {
        val author = resolveRoomMessageAuthor(
            msg = BotModeModels.BotRoomMessage(id = "m1", kind = "bot", botId = "", botName = ""),
            room = room(members = emptyList()),
            bots = emptyList(),
        )
        assertEquals("BOT", author.name)
    }

    @Test
    fun room_signals_map_running_blocked_and_paused() {
        val running = room(running = true).avatarSignals()
        assertTrue(running.running)
        assertFalse(running.blocked)

        val multi = room(running = true, speakingBotIds = listOf("b1", "b2")).avatarSignals()
        assertTrue(multi.working)

        val blocked = room(needsYou = true).avatarSignals()
        assertTrue(blocked.blocked)

        val paused = room(status = "paused").avatarSignals()
        assertTrue(paused.waiting)

        val idle = room().avatarSignals()
        assertFalse(idle.running || idle.working || idle.blocked || idle.waiting || idle.error)
    }
}