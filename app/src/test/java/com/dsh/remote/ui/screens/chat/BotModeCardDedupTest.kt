package com.dsh.remote.ui.screens.chat

import com.dsh.remote.gateway.BotModeModels
import com.dsh.remote.gateway.DshCards
import com.dsh.remote.gateway.LiveSession
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Bot 单聊里通用 DSH 卡与 botmode 卡对同一提问/审批各渲染一次（重复卡片）。
 * botmode 卡是权威通道（提交走 question.decide / approval.decide），
 * 这里验证按内容指纹剔除通用侧重复项，且保留 botmode 没有的卡。
 */
class BotModeCardDedupTest {

    private fun genericQuestionCard(header: String, question: String) = DshCards.Card(
        callId = "call-1",
        kind = DshCards.Kind.QUESTION,
        title = header,
        questions = listOf(
            DshCards.Question(id = "q1", question = question, header = header),
        ),
    )

    private fun botQuestion(header: String, question: String) = BotModeModels.BotQuestion(
        id = "bq-1",
        botId = "b1",
        botName = "a",
        questions = listOf(
            BotModeModels.BotQuestionItem(id = "q1", header = header, question = question),
        ),
    )

    private fun genericApproval(tool: String, reason: String) = LiveSession.PendingApproval(
        eventId = "e1",
        agentId = "b1",
        toolName = tool,
        callId = "c1",
        reason = reason,
    )

    private fun botApproval(tool: String, reason: String) = BotModeModels.BotApproval(
        id = "ba-1",
        botId = "b1",
        toolName = tool,
        reason = reason,
    )

    @Test
    fun `无 botmode 提问时通用卡原样保留`() {
        val cards = listOf(genericQuestionCard("接龙如何继续", "b 调用失败且会话串台，你想怎么处理？"))
        assertEquals(cards, BotModeCardDedup.dedupCards(cards, emptyList()))
    }

    @Test
    fun `同一提问被 botmode 收录时通用卡被剔除`() {
        val q = "b 调用失败且会话串台，它在接「花开富贵」那条旧链。你想怎么处理这场 5 回合接龙？"
        val cards = listOf(genericQuestionCard("接龙如何继续", q))
        val result = BotModeCardDedup.dedupCards(cards, listOf(botQuestion("接龙如何继续", q)))
        assertEquals(0, result.size)
    }

    @Test
    fun `内容不同的提问保留`() {
        val cards = listOf(genericQuestionCard("标题一", "这是完全不同的另一个问题需要你来回答明白吗？"))
        val result = BotModeCardDedup.dedupCards(
            cards,
            listOf(botQuestion("接龙如何继续", "b 调用失败且会话串台你想怎么处理这场五回合接龙？")),
        )
        assertEquals(1, result.size)
    }

    @Test
    fun `botmode 正文带前缀时仍视为同一提问`() {
        val cards = listOf(genericQuestionCard("接龙如何继续", "b 调用失败且会话串台，你想怎么处理这场五回合接龙？"))
        val result = BotModeCardDedup.dedupCards(
            cards,
            listOf(botQuestion("", "接龙如何继续 b 调用失败且会话串台，你想怎么处理这场五回合接龙？")),
        )
        assertEquals(0, result.size)
    }

    @Test
    fun `计划审查卡无提问项时保留`() {
        val plan = DshCards.Card(callId = "p1", kind = DshCards.Kind.PLAN_REVIEW, title = "计划审查", body = "步骤一\n步骤二")
        val result = BotModeCardDedup.dedupCards(
            listOf(plan),
            listOf(botQuestion("接龙如何继续", "b 调用失败且会话串台你想怎么处理这场五回合接龙？")),
        )
        assertEquals(1, result.size)
    }

    @Test
    fun `审批卡按工具与理由去重`() {
        val approvals = listOf(
            genericApproval("Bash", "需要执行清理命令"),
            genericApproval("Write", "需要写入配置文件"),
        )
        val result = BotModeCardDedup.dedupApprovals(
            approvals,
            listOf(botApproval("Bash", "需要执行清理命令")),
        )
        assertEquals(1, result.size)
        assertEquals("Write", result.first().toolName)
    }

    @Test
    fun `无 botmode 审批时通用审批原样保留`() {
        val approvals = listOf(genericApproval("Bash", "需要执行清理命令"))
        assertEquals(approvals, BotModeCardDedup.dedupApprovals(approvals, emptyList()))
    }
}
