package com.dsh.remote.gateway

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DshDeliverablesTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun ev(seq: Int, type: String, jsonStr: String): ChatTranscript.Event =
        ChatTranscript.Event(
            seq = seq,
            type = type,
            time = seq * 1000L,
            data = json.parseToJsonElement(jsonStr) as JsonObject,
        )

    @Test
    fun `reduceFromEvents folds deliverables presented and workspace changes per turn`() {
        val events = listOf(
            ev(1, "turn/start", """{"turn":1}"""),
            ev(2, "deliverables/presented", """{"turn":1,"callId":"c1","files":[{"path":"docs/report.md","description":"初版报告"},{"path":"out/chart.png","description":"图表 (preview)"}]}"""),
            ev(3, "deliverables/presented", """{"turn":1,"callId":"c2","files":[{"path":"docs/report.md","description":"最终版报告"}]}"""),
            ev(4, "workspace/changes", """{"turn":1}"""),
            ev(5, "turn/end", """{"turn":1,"reason":{"kind":"completed"}}"""),
        )
        val reduced = DshDeliverables.reduceFromEvents(events)
        val t1 = reduced[1]
        assertNotNull(t1)
        assertEquals(4, t1!!.changesSeq)
        assertEquals(2, t1.presentedFiles.size)
        // 保留首次出现顺序，同时同路径取最新声明与 seq
        assertEquals("docs/report.md", t1.presentedFiles[0].path)
        assertEquals("最终版报告", t1.presentedFiles[0].description)
        assertEquals(3, t1.presentedFiles[0].seq)
        assertEquals("out/chart.png", t1.presentedFiles[1].path)
        assertEquals("图表", t1.presentedFiles[1].description)
    }

    @Test
    fun `parseChangesSummary and parseChangesDiff decode official JSON payloads`() {
        val summaryJson = """{"turn":2,"total":2,"added":15,"deleted":3,"files":[{"path":"/ws/a.kt","display":"a.kt","added":10,"deleted":2},{"path":"/ws/b.png","display":"b.png","added":5,"deleted":1,"binary":true}]}"""
        val summary = DshDeliverables.parseChangesSummary(seq = 18, rawJson = summaryJson)
        assertNotNull(summary)
        assertEquals(2, summary!!.total)
        assertEquals(15, summary.added)
        assertEquals(3, summary.deleted)
        assertTrue(summary.files[1].binary)

        val diffJson = """{"kind":"text","path":"/ws/a.kt","display":"a.kt","before":true,"after":true,"coarse":false,"hunks":[{"oldStart":10,"oldLines":2,"newStart":10,"newLines":3,"lines":[" val x = 1","-val y = 2","+val y = 3","+val z = 4"]}]}"""
        val diff = DshDeliverables.parseChangesDiff(diffJson)
        assertNotNull(diff)
        assertEquals("text", diff!!.kind)
        assertEquals(1, diff.hunks.size)
        assertEquals(4, diff.hunks[0].lines.size)
    }
}
