package com.dsh.remote.ui.screens.chat

import com.dsh.remote.gateway.LiveSession
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RightSidebarTrajectoryTest {

    private fun sampleRecord(
        id: String,
        index: Int,
        seq: Int,
        turn: Int,
        kind: TrajectoryModel.RecordKind,
        durationMs: Long? = null,
        inTok: Int? = null,
        cacheReadTok: Int? = null,
        outTok: Int? = null,
    ) = TrajectoryModel.Record(
        id = id,
        index = index,
        seq = seq,
        turn = turn,
        step = index,
        kind = kind,
        title = "#$index",
        summary = "summary",
        status = "completed",
        startedAtMs = seq * 1000L,
        durationMs = durationMs,
        inputTokens = inTok,
        cacheReadTokens = cacheReadTok,
        cacheWriteTokens = null,
        outputTokens = outTok,
        thinkTokens = null,
        inputDetail = "detail",
        thinkingDetail = "",
        outputDetail = "",
    )

    @Test
    fun findsAnchorRecordAndComputesLazyListIndex() {
        val r1 = sampleRecord("u1", 1, seq = 10, turn = 1, kind = TrajectoryModel.RecordKind.USER)
        val r2 = sampleRecord("m1", 2, seq = 12, turn = 1, kind = TrajectoryModel.RecordKind.MODEL, durationMs = 2000L)
        val r3 = sampleRecord("t1", 3, seq = 15, turn = 2, kind = TrajectoryModel.RecordKind.TOOL, durationMs = 500L)
        val r4 = sampleRecord("m2", 4, seq = 19, turn = 2, kind = TrajectoryModel.RecordKind.MODEL, durationMs = 3000L)

        val anchorBySeq = findAnchorTrajectoryRecord(listOf(r1, r2, r3, r4), anchorTurn = 2, anchorSeq = 15)
        assertEquals("t1", anchorBySeq?.id)

        val anchorByNearest = findAnchorTrajectoryRecord(listOf(r1, r2, r3, r4), anchorTurn = 2, anchorSeq = 16)
        assertEquals("m2", anchorByNearest?.id)

        val g1 = TrajectoryModel.TurnGroup(1, "第 1 轮", listOf(r1, r2), 2000L, 0, 0, 0, 0, 0, 0)
        val g2 = TrajectoryModel.TurnGroup(2, "第 2 轮", listOf(r3, r4), 3500L, 1, 0, 0, 0, 0, 0)

        // hasMoreHistory = true(idx 0) -> g1 header(1), r1(2), r2(3) -> g2 header(4), t1(5), m2(6)
        val idxExpanded = computeLazyItemIndexForRecord(listOf(g1, g2), "m2", hasMoreHistory = true) { _, _ -> false }
        assertEquals(6, idxExpanded)

        // 当第 1 轮折叠时：hasMoreHistory(0) -> g1 header(1) -> g2 header(2), t1(3), m2(4)
        val idxTurn1Collapsed = computeLazyItemIndexForRecord(listOf(g1, g2), "m2", hasMoreHistory = true) { tk, _ -> tk == 1 }
        assertEquals(4, idxTurn1Collapsed)
    }

    @Test
    fun aggregatesDshUsageAndContextFormats() {
        val m1 = sampleRecord("m1", 1, 10, 1, TrajectoryModel.RecordKind.MODEL, durationMs = 4000L, inTok = 2000, cacheReadTok = 8000, outTok = 500)
        val t1 = sampleRecord("t1", 2, 11, 1, TrajectoryModel.RecordKind.TOOL, durationMs = 1500L)
        val tg = TrajectoryModel.TurnGroup(1, "第 1 轮", listOf(m1, t1), 5500L, 1, 0, 0, 2000, 500, 0)
        val ledger = TrajectoryModel.Ledger(listOf(tg), listOf(m1, t1), 5500L, 1, 0, 0)

        val serverUsage = LiveSession.SessionUsageStats(
            turns = 3,
            steps = 79,
            speedText = "183 tok/s",
            cacheHitText = "缓存命中 98%",
            totalText = "5.1M tok",
            cacheHitPercent = 98,
            totalTokens = 5_106_954L,
            uncachedInputTokens = 104_470L,
            cacheReadTokens = 4_951_808L,
            cacheWriteTokens = 0L,
            outputTokens = 50_676L,
            modelMs = 1_035_000L,
            toolMs = 292_000L,
            avgTtftMs = 9600.0,
            contextUsedTokens = 102_400L,
            contextWindowTokens = 1_048_576L,
            compactionPercent = 10,
            systemPromptTokens = 7_200L,
            toolDefTokens = 10_700L,
            conversationTokens = 61_800L,
        )

        val summary = computePerformanceUsage(
            ledger = ledger,
            events = emptyList(),
            items = emptyList(),
            usage = serverUsage,
            turnsFallback = 0,
            stepsFallback = 0,
            speedTextFallback = null,
            cacheHitTextFallback = null,
            totalTextFallback = null,
            activeContextWindow = null,
        )
        assertNotNull(summary)
        assertEquals(3, summary.turns)
        assertEquals(79, summary.steps)
        assertEquals(98, summary.cacheHitPercent)
        assertEquals(10, summary.compactionPercent)
        assertEquals("5,106,954 tok", "${formatCommaTokens(summary.totalTokens)} tok")
        assertEquals("17 分 15 秒", formatChineseDuration(summary.modelMs))
        assertEquals("4 分 52 秒", formatChineseDuration(summary.toolMs))
        assertEquals("9.6 秒", formatChineseDuration(summary.avgTtftMs!!.toLong()))
        assertEquals("~102K / 1M", "${formatContextShort(summary.contextUsedTokens)} / ${formatWindowLabel(summary.contextWindowTokens)}")
    }

    @Test
    fun adaptsPerformanceUsageLayoutTiersForNormalCompactAndTinyScreens() {
        val normal = computeUsageLayoutSpec(availHeightDp = 680f, availWidthDp = 330f, fontScale = 1f)
        val small = computeUsageLayoutSpec(availHeightDp = 500f, availWidthDp = 280f, fontScale = 1f)
        val tiny = computeUsageLayoutSpec(availHeightDp = 390f, availWidthDp = 240f, fontScale = 1f)
        val largeFont = computeUsageLayoutSpec(availHeightDp = 560f, availWidthDp = 300f, fontScale = 1.35f)

        assertEquals(UsageLayoutTier.COMFORTABLE, normal.tier)
        assertEquals(UsageLayoutTier.COMPACT, small.tier)
        assertEquals(UsageLayoutTier.ULTRA_COMPACT, tiny.tier)
        assertEquals(UsageLayoutTier.ULTRA_COMPACT, largeFont.tier)

        org.junit.Assert.assertTrue(normal.cardGapDp > small.cardGapDp)
        org.junit.Assert.assertTrue(small.cardGapDp > tiny.cardGapDp)
        org.junit.Assert.assertTrue(normal.ringSizeDp > small.ringSizeDp)
        org.junit.Assert.assertTrue(small.ringSizeDp > tiny.ringSizeDp)
        org.junit.Assert.assertTrue(normal.cardPadVDp > small.cardPadVDp)
        org.junit.Assert.assertTrue(small.cardPadVDp > tiny.cardPadVDp)
    }

    @Test
    fun buildsFlatItemsAndHitsTimelineSegmentsAccurately() {
        val r1 = sampleRecord("u1", 1, seq = 10, turn = 1, kind = TrajectoryModel.RecordKind.USER, durationMs = 200L)
        val r2 = sampleRecord("m1", 2, seq = 12, turn = 1, kind = TrajectoryModel.RecordKind.MODEL, durationMs = 3000L)
        val r3 = sampleRecord("t1", 3, seq = 15, turn = 2, kind = TrajectoryModel.RecordKind.TOOL, durationMs = 800L)

        val g1 = TrajectoryModel.TurnGroup(1, "第 1 轮", listOf(r1, r2), 3200L, 0, 0, 0, 0, 0, 0)
        val g2 = TrajectoryModel.TurnGroup(2, "第 2 轮", listOf(r3), 800L, 1, 0, 0, 0, 0, 0)

        val expanded = buildFlatTrajectoryItems(
            visibleTurns = listOf(g1, g2),
            hasMoreHistory = true,
            hasAnyRecords = true,
        ) { _, _ -> false }
        // LoadOlder(0), Turn1(1), r1(2), r2(3), Turn2(4), r3(5)
        assertEquals(6, expanded.size)
        assertTrue(expanded[0] is TrajectoryListItem.LoadOlder)
        assertTrue(expanded[2] is TrajectoryListItem.RecordItem)
        assertEquals("u1", (expanded[2] as TrajectoryListItem.RecordItem).record.id)
        assertTrue((expanded[2] as TrajectoryListItem.RecordItem).isFirstInTurn)
        assertTrue((expanded[3] as TrajectoryListItem.RecordItem).isLastInTurn)

        val collapsedTurn1 = buildFlatTrajectoryItems(
            visibleTurns = listOf(g1, g2),
            hasMoreHistory = false,
            hasAnyRecords = true,
        ) { tk, _ -> tk == 1 }
        // Turn1(0), Turn2(1), r3(2)
        assertEquals(3, collapsedTurn1.size)
        assertEquals("t1", (collapsedTurn1[2] as TrajectoryListItem.RecordItem).record.id)

        val segments = buildTimelineSegments(listOf(r1, r2, r3), actualDuration = true)
        assertEquals(3, segments.size)
        assertEquals("u1", hitTestTimelineSegment(segments, 0.01f)?.recordId)
        assertEquals("m1", hitTestTimelineSegment(segments, 0.5f)?.recordId)
        assertEquals("t1", hitTestTimelineSegment(segments, 0.99f)?.recordId)

        // 校验懒加载 rawJson 与大小写无关查询
        val lazyRec = r1.copy(
            rawJson = "",
            rawEventData = buildJsonObject { put("tool", "edit") },
            title = "EditFile",
        )
        assertTrue(lazyRec.resolveRawJson().contains("\"tool\":\"edit\""))
        assertTrue(lazyRec.matchesQuery("editfile"))
        assertTrue(lazyRec.matchesQuery("#1"))
    }
}
