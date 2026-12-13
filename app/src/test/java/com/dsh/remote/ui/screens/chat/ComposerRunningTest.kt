package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 输入栏「回复中」判定回归：
 * 群聊只认房间自身 running，绝不能被进入 BOT 模式时打开的私聊 session 的 runningFlow 污染。
 * 复现场景 room_67b44836ee：两条回复已 settled，私聊 runningFlow 残留 true，
 * 旧逻辑把 isRunning 顶成 true，输入栏永久显示「AI 回复中，输入将加入排队…」只能靠打断清除。
 */
class ComposerRunningTest {

    @Test
    fun settledRoomIgnoresStalePrivateChatRunning() {
        // 群聊已收敛（room.running=false），私聊 session 残留 running=true —— 不得显示回复中。
        assertFalse(
            resolveComposerRunning(
                mode = ChatMode.BOT,
                liveRunning = true,
                activeBotRunning = false,
                inRoom = true,
                roomRunning = false,
            )
        )
    }

    @Test
    fun runningRoomStillShowsBusy() {
        assertTrue(
            resolveComposerRunning(
                mode = ChatMode.BOT,
                liveRunning = false,
                activeBotRunning = false,
                inRoom = true,
                roomRunning = true,
            )
        )
    }

    @Test
    fun singleBotChatKeepsLiveRunning() {
        // 单聊 / BOT 私聊维持原语义：live 在跑就算回复中。
        assertTrue(
            resolveComposerRunning(
                mode = ChatMode.BOT,
                liveRunning = true,
                activeBotRunning = false,
                inRoom = false,
                roomRunning = false,
            )
        )
    }

    @Test
    fun singleBotChatKeepsBotRunning() {
        assertTrue(
            resolveComposerRunning(
                mode = ChatMode.BOT,
                liveRunning = false,
                activeBotRunning = true,
                inRoom = false,
                roomRunning = false,
            )
        )
    }

    @Test
    fun harnessModeUsesOnlyLiveRunning() {
        assertTrue(
            resolveComposerRunning(
                mode = ChatMode.HARNESS,
                liveRunning = true,
                activeBotRunning = true,
                inRoom = false,
                roomRunning = false,
            )
        )
        assertFalse(
            resolveComposerRunning(
                mode = ChatMode.HARNESS,
                liveRunning = false,
                activeBotRunning = true,
                inRoom = false,
                roomRunning = false,
            )
        )
    }

    @Test
    fun settledRoomIgnoresStaleBotRunningToo() {
        // 群聊时 activeBot 恒为 null；即便误传 activeBotRunning=true 也不影响群聊判定。
        assertFalse(
            resolveComposerRunning(
                mode = ChatMode.BOT,
                liveRunning = true,
                activeBotRunning = true,
                inRoom = true,
                roomRunning = false,
            )
        )
    }
}
