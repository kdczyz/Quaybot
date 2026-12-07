package com.dsh.remote.gateway

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ChatTranscript 状态机单测：验证与 dsh-Go transcript.dart 行为一致。
 * 覆盖：思考行、工具完成/运行中、上下文注入、turn 结束、流式草稿聚合。
 */
class ChatTranscriptTest {

    private fun ev(seq: Int, type: String, data: String): ChatTranscript.Event =
        ChatTranscript.Event(
            seq = seq,
            type = type,
            time = seq.toLong(),
            data = Json.parseToJsonElement(data).jsonObject,
        )

    @Test
    fun `user attachments keep names sizes and durable ids for cards and thumbnails`() {
        val t = ChatTranscript()
        t.applySnapshot(
            listOf(
                ev(1, "user/message", """
                    {"source":{"kind":"user","rpcId":"req-1"},"content":[
                      {"type":"text","text":"看这两份"},
                      {"type":"file","attachment":{"attachmentId":"sha-file","name":"校内奖助学金附件3.docx","bytes":133120}},
                      {"type":"image","attachment":{"attachmentId":"sha-img","mediaType":"image/jpeg",
                       "bytes":2048,"width":800,"height":600,"name":"a.jpg"}}
                    ]}
                """.trimIndent()),
            ),
            newCursor = 1, hasMore = false, cwd = "/tmp", isResync = false,
        )
        val item = t.items().single { it.kind == ChatTranscript.Kind.User }
        assertEquals(2, item.attachments.size)
        assertEquals(1, item.images)
        assertEquals(1, item.files)
        val file = item.attachments.single { !it.isImage }
        assertEquals("校内奖助学金附件3.docx", file.name)
        assertEquals(133120L, file.bytes)
        assertEquals("sha-file", file.attachmentId)
        val image = item.attachments.single { it.isImage }
        assertEquals("image/jpeg", image.mediaType)
        assertEquals(800, image.width)
        assertEquals(600, image.height)
        assertEquals("a.jpg", image.name)
        assertEquals("sha-img", image.attachmentId)
        assertEquals("", image.inlineRef)
    }

    @Test
    fun `inline image data becomes a displayable attachment ref`() {
        val t = ChatTranscript()
        t.applySnapshot(
            listOf(
                ev(1, "user/message", """
                    {"source":{"kind":"user"},"content":[
                      {"type":"image","mediaType":"image/png","data":"QUJD","name":"paste.png"}
                    ]}
                """.trimIndent()),
            ),
            newCursor = 1, hasMore = false, cwd = "/tmp", isResync = false,
        )
        val image = t.items().single { it.kind == ChatTranscript.Kind.User }.attachments.single()
        assertTrue(image.isImage)
        assertEquals("data:image/png;base64,QUJD", image.inlineRef)
        assertEquals("paste.png", image.name)
    }

    @Test
    fun `compaction events become a trajectory item with real counts and summary`() {
        // 取自本机真实会话 session-9944e53d 的 /compact 事件（seq 40 附近）
        val t = ChatTranscript()
        t.applySnapshot(
            listOf(
                ev(1, "user/message", """{"source":{"kind":"user"},"content":[{"type":"text","text":"检查 ssh"}]}"""),
                ev(2, "compaction/start", """{"compactionId":"4db6765e-ed80-4e94-ad03-e4f6de325af6","sourceCommandId":"cmd-1b3ced18-4","turn":null}"""),
                ev(3, "compaction/summary", """
                    {"compactionId":"4db6765e-ed80-4e94-ad03-e4f6de325af6",
                     "sourceCommandId":"cmd-1b3ced18-4",
                     "summary":[{"type":"text","text":"## Primary Request\n- ssh 检查"}],
                     "shadowedRange":{"start":1,"end":9},
                     "shadowedSeqs":[1,2,3,4,5,6,7,8,9],
                     "shadowedTokenCount":6551,
                     "provider":"custom_82088","model":"workbuddy/cn:hy4flash-free"}
                """.trimIndent()),
                ev(4, "compaction/end", """{"compactionId":"4db6765e-ed80-4e94-ad03-e4f6de325af6","sourceCommandId":"cmd-1b3ced18-4","turn":null}"""),
            ),
            newCursor = 4, hasMore = false, cwd = "/home/ubuntu", isResync = false,
        )
        val cmp = t.items().single { it.kind == ChatTranscript.Kind.Compaction }
        val info = cmp.compactionInfo
        assertNotNull(info)
        assertEquals(9, info!!.itemsCount)
        assertEquals(6551, info.tokens)
        assertTrue(info.summary.startsWith("## Primary Request"))
        assertEquals(false, info.running)
        assertEquals(false, info.failed)
    }

    @Test
    fun `rejected compaction keeps the error and stays expandable`() {
        val t = ChatTranscript()
        t.applySnapshot(
            listOf(
                ev(1, "compaction/start", """{"compactionId":"12b3647c","sourceCommandId":"cmd-5","turn":null}"""),
                ev(2, "compaction/end", """{"compactionId":"12b3647c","sourceCommandId":"cmd-5","turn":null,"error":"summary is not smaller than the shadowed content (967 estimated framed tokens >= 902)"}"""),
            ),
            newCursor = 2, hasMore = false, cwd = "/home/ubuntu", isResync = false,
        )
        val info = t.items().single { it.kind == ChatTranscript.Kind.Compaction }.compactionInfo!!
        assertTrue(info.failed)
        assertTrue(info.error.contains("967"))
        assertEquals(false, info.running)
    }

    @Test
    fun `synthetic context injection becomes Context item`() {
        val t = ChatTranscript()
        // 真实 DSH 数据：source.kind = time-context
        t.applySnapshot(
            listOf(
                ev(1, "user/message", """{"source":{"kind":"time-context"},"content":[{"type":"text","text":"Current time: 2026-11-16 01:45 (Asia/Shanghai)"}]}"""),
                ev(2, "user/message", """{"source":{"kind":"skill-catalog"},"content":[{"type":"text","text":"Available skills:\n- dsh-doc\n- office"}]}"""),
                ev(3, "user/message", """{"source":{"kind":"user"},"content":[{"type":"text","text":"查一下这台机器"}]}"""),
            ),
            newCursor = 3, hasMore = false, cwd = "/home/ubuntu", isResync = false,
        )
        val items = t.items()
        val ctx = items.filter { it.kind == ChatTranscript.Kind.Context }
        assertEquals(2, ctx.size)
        assertEquals("time-context", ctx[0].contextKind)
        assertTrue(ctx[0].contextDetail.contains("Current time"))
        assertEquals("skill-catalog", ctx[1].contextKind)
        // 真人消息仍然只有一条
        assertEquals(1, items.count { it.kind == ChatTranscript.Kind.User })
    }

    @Test
    fun `assistant reasoning becomes Thinking item`() {
        val t = ChatTranscript()
        t.applySnapshot(
            listOf(
                ev(1, "assistant/message", """{"turn":1,"step":1,"message":{"content":[
                    {"type":"reasoning","text":"用户在问配置，需要先跑命令"},
                    {"type":"text","text":"我来看看"}]}}"""),
            ),
            newCursor = 1, hasMore = false, cwd = "/home/ubuntu", isResync = false,
        )
        val items = t.items()
        val thinking = items.first { it.kind == ChatTranscript.Kind.Thinking }
        assertEquals("用户在问配置，需要先跑命令", thinking.text)
        assertEquals("我来看看", items.first { it.kind == ChatTranscript.Kind.Assistant }.text)
    }

    @Test
    fun `tool call then result becomes succeeded tool item`() {
        val t = ChatTranscript()
        t.applySnapshot(
            listOf(
                ev(1, "tool/call", """{"turn":1,"step":1,"callId":"call_a","name":"bash","arguments":"{\"command\":\"ls\",\"description\":\"List files\"}"}"""),
                ev(2, "tool/result", """{"turn":1,"step":1,"message":{"role":"tool","toolCallId":"call_a","content":[{"type":"text","text":"a.txt\nb.txt"}]}}"""),
            ),
            newCursor = 2, hasMore = false, cwd = "/home/ubuntu", isResync = false,
        )
        val tool = t.items().first { it.kind == ChatTranscript.Kind.Tool }
        assertEquals("bash", tool.tool?.name)
        assertEquals(ChatTranscript.ToolStatus.SUCCEEDED, tool.toolStatus)
        assertTrue(tool.toolResult.contains("a.txt"))
    }

    @Test
    fun `tool without result stays running then cancelled at turn end`() {
        val t = ChatTranscript()
        t.applySnapshot(
            listOf(
                ev(1, "tool/call", """{"turn":1,"step":1,"callId":"call_b","name":"bash","arguments":"{}"}"""),
            ),
            newCursor = 1, hasMore = false, cwd = "/home/ubuntu", isResync = false,
        )
        assertEquals(ChatTranscript.ToolStatus.RUNNING, t.items().first { it.kind == ChatTranscript.Kind.Tool }.toolStatus)

        t.applyEvent(ev(2, "turn/end", """{"turn":1,"reason":{"kind":"aborted"}}"""))
        val after = t.items()
        assertEquals(ChatTranscript.ToolStatus.CANCELLED, after.first { it.kind == ChatTranscript.Kind.Tool }.toolStatus)
        // aborted → Notice
        assertTrue(after.any { it.kind == ChatTranscript.Kind.Notice })
    }

    @Test
    fun `streaming draft aggregates deltas and settle replaces it`() {
        val t = ChatTranscript()
        t.applySnapshot(emptyList(), newCursor = 0, hasMore = false, cwd = "/home/ubuntu", isResync = false)
        t.applyStreamStarted("att1", 1, 1)
        t.applyChunk("att1", 0, ChatTranscript.StreamChunk(type = "text-delta", blockIndex = 0, text = "你"))
        t.applyChunk("att1", 1, ChatTranscript.StreamChunk(type = "text-delta", blockIndex = 0, text = "好"))
        // 接收端已全量累积，但显示端按队列节拍推进：先吐 "你"，再吐 "好"。
        assertEquals(2, t.receivedTextChars("att1"))
        assertTrue(t.advanceDisplay("att1", 1))
        assertEquals("你", t.items().first { it.kind == ChatTranscript.Kind.Assistant }.text)
        assertTrue(t.advanceDisplay("att1", 1))
        val streaming = t.items().first { it.kind == ChatTranscript.Kind.Assistant }
        assertEquals("你好", streaming.text)
        assertTrue(streaming.streaming)

        // settle：assistant/message 到达 → 草稿清除
        t.applyEvent(ev(10, "assistant/message", """{"turn":1,"step":1,"message":{"content":[{"type":"text","text":"你好！"}]}}"""))
        val settled = t.items()
        assertTrue(settled.none { it.streaming })
        assertTrue(settled.any { it.kind == ChatTranscript.Kind.Assistant && it.text == "你好！" })
    }

    @Test
    fun `tool result boolean isError and meta are parsed accurately`() {
        val t = ChatTranscript()
        t.applySnapshot(
            listOf(
                ev(1, "turn/start", """{"turn":1}"""),
                ev(2, "tool/call", """{"turn":1,"step":1,"callId":"c_err","name":"web_search","arguments":"{\"queries\":[\"test\"]}"}"""),
                ev(3, "tool/result", """{"turn":1,"step":1,"message":{"role":"tool","toolCallId":"c_err","isError":true,"content":[{"type":"text","text":"network timeout"}]},"error":{"name":"ToolError","code":"TIMEOUT","reason":"timed out"},"meta":{"truncated":false,"sources":[]}}"""),
                ev(4, "turn/end", """{"turn":1,"reason":{"kind":"completed"}}"""),
            ),
            newCursor = 4, hasMore = false, cwd = "/home/ubuntu", isResync = false,
        )
        val tool = t.items().first { it.kind == ChatTranscript.Kind.Tool }
        assertEquals(ChatTranscript.ToolStatus.FAILED, tool.toolStatus)
        assertTrue(tool.toolError)
        assertEquals("TIMEOUT", tool.toolErrorCode)
        assertNotNull(tool.toolMeta)
    }

    @Test
    fun `streaming tool-call-delta creates preparing tool item`() {
        val t = ChatTranscript()
        t.applySnapshot(emptyList(), newCursor = 0, hasMore = false, cwd = "/home/ubuntu", isResync = false)
        t.applyStreamStarted("att2", 1, 1)
        t.applyChunk("att2", 0, ChatTranscript.StreamChunk(
            type = "tool-call-delta",
            blockIndex = 0,
            toolId = "call_live_1",
            toolName = "web_search",
            argumentsDelta = """{"queries":["dsh"]}""",
        ))
        val items = t.items()
        val tool = items.firstOrNull { it.kind == ChatTranscript.Kind.Tool }
        assertNotNull(tool)
        assertEquals(ChatTranscript.ToolStatus.STREAMING, tool!!.toolStatus)
        assertEquals("web_search", tool.tool?.name)
    }

    @Test
    fun `llm retry and compaction events fold into transcript`() {
        val t = ChatTranscript()
        t.applySnapshot(
            listOf(
                ev(1, "llm/retry", """{"turn":1,"step":1,"retryId":"r1","retry":1,"maxRetries":3,"delayMs":2000,"failure":{"code":"RATE_LIMIT","message":"429"}}"""),
                ev(2, "compaction/start", """{"compactionId":"cmp1"}"""),
                ev(3, "compaction/summary", """{"compactionId":"cmp1","compactedCount":12,"estimatedTokens":3400,"summary":"摘要内容"}"""),
                ev(4, "compaction/end", """{"compactionId":"cmp1"}"""),
            ),
            newCursor = 4, hasMore = false, cwd = "/home/ubuntu", isResync = false,
        )
        val items = t.items()
        val retry = items.first { it.kind == ChatTranscript.Kind.Retry }
        assertEquals(1, retry.retryInfo?.retry)
        assertEquals("429", retry.retryInfo?.failureMessage)
        val cmp = items.first { it.kind == ChatTranscript.Kind.Compaction }
        assertEquals(false, cmp.compactionInfo?.running)
        assertEquals(12, cmp.compactionInfo?.itemsCount)
    }

    @Test
    fun `merge preserves both Thinking and Assistant sharing same seq`() {
        val t = ChatTranscript()
        t.seedFromCache(
            listOf(
                ChatTranscript.ChatItem(ChatTranscript.Kind.User, 1, "u1", text = "hi"),
                ChatTranscript.ChatItem(ChatTranscript.Kind.Thinking, 2, "th2", text = "think"),
                ChatTranscript.ChatItem(ChatTranscript.Kind.Assistant, 2, "m1.0", text = "hello"),
            ),
            cachedCursor = 2,
        )
        t.applySnapshot(
            events = listOf(
                ev(2, "assistant/message", """{"turn":1,"step":0,"message":{"content":[
                    {"type":"reasoning","text":"think"},
                    {"type":"text","text":"hello"}
                ]}}"""),
                ev(3, "user/message", """{"source":{"kind":"user"},"content":[{"type":"text","text":"next"}]}"""),
            ),
            newCursor = 3,
            hasMore = false,
            cwd = "/home/ubuntu",
            isResync = true,
        )
        val items = t.items()
        assertTrue(items.any { it.kind == ChatTranscript.Kind.Thinking && it.seq == 2 })
        assertTrue(items.any { it.kind == ChatTranscript.Kind.Assistant && it.seq == 2 })
        assertTrue(items.any { it.kind == ChatTranscript.Kind.User && it.seq == 3 })
    }

    @Test
    fun `stream text deltas do not invalidate durable sidebar revision`() {
        val t = ChatTranscript()
        val initial = t.durableVersion.value
        t.applyStreamStarted("att1", turn = 1, step = 0)
        t.applyChunk("att1", 0, ChatTranscript.StreamChunk("text-delta", blockIndex = 0, text = "hello"))
        assertEquals(initial, t.durableVersion.value)

        t.applyEvent(ev(1, "assistant/message", """{"turn":1,"step":0,"message":{"content":[{"type":"text","text":"hello"}]}}"""))
        assertEquals(initial + 1, t.durableVersion.value)
    }

    @Test
    fun `concurrent mutations and reads do not throw ConcurrentModificationException`() {
        val t = ChatTranscript()
        val errors = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val writer = Thread {
            runCatching {
                for (i in 1..400) {
                    t.applyEvent(ev(i * 3 - 2, "turn/start", """{"turn":$i}"""))
                    t.applyStreamStarted("att$i", i, 0)
                    t.applyChunk("att$i", 0, ChatTranscript.StreamChunk("text-delta", blockIndex = 0, text = "chunk-$i"))
                    t.applyEvent(ev(i * 3 - 1, "assistant/message", """{"turn":$i,"step":0,"message":{"content":[{"type":"text","text":"msg-$i"}]}}"""))
                    t.applyEvent(ev(i * 3, "turn/end", """{"turn":$i,"reason":{"kind":"completed"}}"""))
                }
            }.onFailure { errors.add(it) }
        }
        val reader = Thread {
            runCatching {
                repeat(400) {
                    t.items()
                    t.running
                    t.activeTurnStartTime
                    t.minLogSeq
                }
            }.onFailure { errors.add(it) }
        }
        writer.start()
        reader.start()
        writer.join()
        reader.join()
        assertTrue("Unexpected concurrent errors: $errors", errors.isEmpty())
    }

    @Test
    fun `mergeCardsList deduplicates waterfall fallback key and toolCards against projection`() {
        val q = DshCards.Question(id = "q1", question = "继续执行吗？")
        val wfCard = DshCards.Card(
            callId = "waterfall:ev_1",
            kind = DshCards.Kind.QUESTION,
            title = "需要你回答",
            questions = listOf(q),
            settled = false,
        )
        val toolCard = wfCard.copy(callId = "call_real_1")
        val projCard = wfCard.copy(callId = "call_real_1")

        // waterfall 无 callId 与 toolCards 真实 callId 同题目时不重复
        val merged1 = DshCards.mergeCardsList(emptyList(), listOf(wfCard), listOf(toolCard))
        assertEquals(1, merged1.size)

        // projection 与 waterfall / toolCards 并存时不重复
        val merged2 = DshCards.mergeCardsList(listOf(projCard), listOf(wfCard), listOf(toolCard))
        assertEquals(1, merged2.size)
        assertEquals("call_real_1", merged2[0].callId)
    }

    @Test
    fun `user message carries rpcId and folds duplicate snapshot replay by requestId`() {
        val t = ChatTranscript()
        val userEvent = { seq: Int ->
            ev(seq, "user/message", """{"source":{"kind":"user","rpcId":"req-42"},"content":[{"type":"text","text":"检查日志"}]}""")
        }
        t.applySnapshot(
            listOf(userEvent(10)),
            newCursor = 10, hasMore = false, cwd = "/home/ubuntu", isResync = false,
        )
        val first = t.items().first { it.kind == ChatTranscript.Kind.User }
        assertEquals("req-42", first.rpcId)
        assertEquals("u:req-42", first.key)

        // 网关卡顿重连：同一 requestId 的消息在 snapshot 里以不同 seq 再次出现
        t.applySnapshot(
            listOf(userEvent(11)),
            newCursor = 11, hasMore = false, cwd = "/home/ubuntu", isResync = true,
        )
        // 仍只有一条 user 行，且是折叠后的稳定 key
        assertEquals(1, t.items().count { it.kind == ChatTranscript.Kind.User })
        assertEquals("u:req-42", t.items().first { it.kind == ChatTranscript.Kind.User }.key)
    }

    @Test
    fun `draft tool and assistant items do not duplicate durable committed rows`() {
        val t = ChatTranscript()
        t.applyEvent(ev(1, "turn/start", """{"turn":1}"""))
        // 先来流式草稿（step 未就绪时 default 0）
        t.applyStreamStarted("att1", turn = 1, step = 0)
        t.applyChunk("att1", 0, ChatTranscript.StreamChunk("block-start", blockIndex = 0, blockType = "text"))
        t.applyChunk("att1", 1, ChatTranscript.StreamChunk("text-delta", blockIndex = 0, text = "已找到问题"))
        t.applyChunk("att1", 2, ChatTranscript.StreamChunk("block-start", blockIndex = 1, blockType = "tool-call"))
        t.applyChunk("att1", 3, ChatTranscript.StreamChunk("tool-call-delta", blockIndex = 1, toolId = "", toolName = "bash", argumentsDelta = """{"cmd":"ls"}"""))

        // 随后 durable 提交了 step=1 的工具和回复
        t.applyEvent(ev(2, "tool/call", """{"turn":1,"step":1,"callId":"c1","name":"bash","arguments":"{\"cmd\":\"ls\"}"}"""))
        t.applyEvent(ev(3, "assistant/message", """{"turn":1,"step":1,"message":{"content":[{"type":"text","text":"已找到问题"}]}}"""))

        val items = t.items()
        assertEquals(1, items.count { it.kind == ChatTranscript.Kind.Tool })
        assertEquals(1, items.count { it.kind == ChatTranscript.Kind.Assistant })
    }
}
