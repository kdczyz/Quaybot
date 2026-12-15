package com.dsh.remote.ui.screens.chat

import com.dsh.remote.gateway.BotModeModels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BOT 模式群头像堆叠布局（1~4 个，最多 4 个）与群成员形象解析单测。
 */
class BotGroupAvatarStackTest {

    private fun bot(
        id: String,
        name: String = "Bot-$id",
        avatarId: String? = null,
        color: String = "#4d6bfe",
    ) = BotModeModels.BotInfo(
        id = id,
        name = name,
        color = color,
        avatar = avatarId?.let { BotModeModels.BotAvatarConfig(avatarId = it, color = color) },
    )

    private fun member(
        id: String,
        name: String = "Member-$id",
        avatarId: String? = null,
        color: String = "#2f9e6e",
    ) = BotModeModels.BotRoomMember(
        id = id,
        name = name,
        color = color,
        avatar = avatarId?.let { BotModeModels.BotAvatarConfig(avatarId = it, color = color) },
    )

    @Test
    fun slots_match_member_count_and_cap_at_four() {
        assertTrue(computeGroupAvatarSlots(0).isEmpty())
        assertTrue(computeGroupAvatarSlots(-2).isEmpty())
        assertEquals(1, computeGroupAvatarSlots(1).size)
        assertEquals(2, computeGroupAvatarSlots(2).size)
        assertEquals(3, computeGroupAvatarSlots(3).size)
        assertEquals(4, computeGroupAvatarSlots(4).size)
        assertEquals(MAX_GROUP_STACK_AVATARS, computeGroupAvatarSlots(5).size)
        assertEquals(MAX_GROUP_STACK_AVATARS, computeGroupAvatarSlots(12).size)
    }

    @Test
    fun all_slots_stay_within_unit_bounds_with_monotonic_z_order() {
        for (count in 1..6) {
            val slots = computeGroupAvatarSlots(count)
            slots.forEach { slot ->
                val half = slot.sizeFraction / 2f
                assertTrue("sizeFraction > 0 for count=$count", slot.sizeFraction > 0f)
                assertTrue("left >= 0 for count=$count", slot.centerX - half >= -1e-4f)
                assertTrue("right <= 1 for count=$count", slot.centerX + half <= 1f + 1e-4f)
                assertTrue("top >= 0 for count=$count", slot.centerY - half >= -1e-4f)
                assertTrue("bottom <= 1 for count=$count", slot.centerY + half <= 1f + 1e-4f)
            }
            for (i in 1 until slots.size) {
                assertTrue("zIndex strictly increases for count=$count", slots[i].zIndex > slots[i - 1].zIndex)
            }
        }
    }

    @Test
    fun resolve_group_avatars_preserves_order_and_caps_at_four() {
        val bots = (1..6).map { bot("b$it", name = "机器人$it", avatarId = "mochi") }
        val room = BotModeModels.BotRoomInfo(
            id = "r1",
            name = "六人群",
            memberIds = bots.map { it.id },
        )

        val resolved = room.resolveGroupAvatars(bots)
        assertEquals(listOf("b1", "b2", "b3", "b4"), resolved.map { it.id })
        assertEquals(listOf("机器人1", "机器人2", "机器人3", "机器人4"), resolved.map { it.name })
    }

    @Test
    fun resolve_group_avatars_scales_for_one_two_three_members() {
        val bots = listOf(bot("b1"), bot("b2"), bot("b3"))
        for (n in 1..3) {
            val ids = bots.take(n).map { it.id }
            val room = BotModeModels.BotRoomInfo(id = "r-$n", name = "群$n", memberIds = ids)
            assertEquals(ids, room.resolveGroupAvatars(bots).map { it.id })
        }
    }

    @Test
    fun resolve_group_avatars_prefers_live_bot_avatar_then_member_then_fallback() {
        val bots = listOf(
            bot("b1", name = "最新名字", avatarId = "guardian", color = "#112233"),
            bot("b2", name = "无头像BOT", avatarId = null, color = "#445566"),
        )
        val room = BotModeModels.BotRoomInfo(
            id = "r1",
            name = "测试群",
            memberIds = listOf("b1", "b2", "b3"),
            members = listOf(
                member("b1", name = "旧名字", avatarId = "ghost", color = "#999999"),
                member("b2", name = "成员快照", avatarId = "spark", color = "#abcdef"),
            ),
        )

        val resolved = room.resolveGroupAvatars(bots)
        assertEquals(3, resolved.size)
        // b1: 优先使用全局 BOT 名单中最新头像与名称
        assertEquals("最新名字", resolved[0].name)
        assertEquals("guardian", resolved[0].prefs.avatarId)
        assertEquals("#112233", resolved[0].prefs.color)
        // b2: 全局 BOT 缺头像时退化到成员快照头像
        assertEquals("spark", resolved[1].prefs.avatarId)
        assertEquals("#abcdef", resolved[1].prefs.color)
        // b3: 不在名单也不在快照时兜底生成确定性有效形象
        assertTrue(resolved[2].prefs.avatarId.isNotBlank())
        assertTrue(resolved[2].prefs.definitionJson.isNotBlank())
    }

    @Test
    fun resolve_group_avatars_marks_speaking_only_when_room_is_running() {
        val bots = listOf(bot("b1"), bot("b2"), bot("b3"))
        val runningRoom = BotModeModels.BotRoomInfo(
            id = "r1",
            name = "讨论群",
            memberIds = listOf("b1", "b2", "b3"),
            running = true,
            currentSpeakerId = "b2",
            speakingBotIds = listOf("b2", "b3"),
        )
        val runningResolved = runningRoom.resolveGroupAvatars(bots)
        assertFalse(runningResolved[0].isSpeaking)
        assertTrue(runningResolved[1].isSpeaking)
        assertTrue(runningResolved[2].isSpeaking)

        val idleResolved = runningRoom.copy(running = false).resolveGroupAvatars(bots)
        assertTrue(idleResolved.none { it.isSpeaking })
    }

    @Test
    fun prioritize_speaker_brings_fifth_member_into_top_four_stack() {
        val bots = (1..5).map { bot("b$it") }
        val room = BotModeModels.BotRoomInfo(
            id = "r1",
            name = "五人群",
            memberIds = bots.map { it.id },
            running = true,
            currentSpeakerId = "b5",
        )

        // 侧边栏（默认 prioritizeSpeaker=false）保持稳定的前 4 名
        assertEquals(
            listOf("b1", "b2", "b3", "b4"),
            room.resolveGroupAvatars(bots, prioritizeSpeaker = false).map { it.id },
        )
        // 群聊顶部（prioritizeSpeaker=true）把当前发言者换入第 4 槽，确保正在发言的 BOT 可见
        val topResolved = room.resolveGroupAvatars(bots, prioritizeSpeaker = true)
        assertEquals(listOf("b1", "b2", "b3", "b5"), topResolved.map { it.id })
        assertTrue(topResolved.last().isSpeaking)
    }

    @Test
    fun resolve_group_avatars_deduplicates_and_handles_members_only_room() {
        val room = BotModeModels.BotRoomInfo(
            id = "r1",
            name = "仅成员快照群",
            memberIds = emptyList(),
            members = listOf(member("b1"), member(""), member("b1"), member("b2")),
        )
        assertEquals(listOf("b1", "b2"), room.resolveGroupAvatars(emptyList()).map { it.id })
    }
}
