package com.dsh.remote.gateway

import com.dsh.remote.gateway.ChatTranscript.ChatItem
import com.dsh.remote.gateway.ChatTranscript.Kind
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 本地缓存 + 增量同步的核心契约：
 *
 * 1. 缓存底座与远端窗口按 seq 归并，不重复、不丢行；
 * 2. 同 seq 以远端为准（缓存里陈旧的工具状态会被刷新）；
 * 3. 收到完整 snapshot 时丢弃底座；
 * 4. 增量 snapshot（isResync）保留底座。
 */
class SessionCacheMergeTest {

    private fun item(seq: Int, key: String, text: String = "t$seq", kind: Kind = Kind.Assistant) =
        ChatItem(kind = kind, seq = seq, key = key, text = text)

    private fun event(seq: Int, type: String, data: JsonObject = buildJsonObject { }) =
        ChatTranscript.Event(seq = seq, type = type, time = 0L, data = data)

    @Test
    fun `cache seed merges with live window by seq`() {
        val t = ChatTranscript()
        // 缓存里有 1..3
        t.seedFromCache(
            listOf(item(1, "u1", kind = Kind.User), item(2, "m0.0"), item(3, "m0.1")),
            cachedCursor = 3,
        )
        // 远端窗口只回 3..5（3 重叠）
        t.applySnapshot(
            events = listOf(
                event(3, "assistant/message", buildJsonObject {
                    put("turn", 0); put("step", 1)
                    put("message", buildJsonObject {
                        put("blocks", kotlinx.serialization.json.buildJsonArray {
                            add(buildJsonObject { put("type", "text"); put("text", "m0.1") })
                        })
                    })
                }),
                event(4, "user/message", buildJsonObject {
                    put("source", buildJsonObject { put("kind", "user") })
                    put("blocks", kotlinx.serialization.json.buildJsonArray {
                        add(buildJsonObject { put("type", "text"); put("text", "u2") })
                    })
                }),
                event(5, "assistant/message", buildJsonObject {
                    put("turn", 1); put("step", 0)
                    put("message", buildJsonObject {
                        put("blocks", kotlinx.serialization.json.buildJsonArray {
                            add(buildJsonObject { put("type", "text"); put("text", "m1.0") })
                        })
                    })
                }),
            ),
            newCursor = 5,
            hasMore = false,
            cwd = "/home/ubuntu",
            isResync = true,   // 增量补帧：保留底座
        )

        val items = t.items()
        val seqs = items.map { it.seq }.filter { it >= 0 }
        // 1,2 来自缓存；3,4,5 来自远端窗口 —— 3 只出现一次
        assertEquals(listOf(1, 2, 3, 4, 5), seqs)
        // key 不重复
        val keys = items.map { it.key }.filter { it.isNotEmpty() }
        assertEquals(keys.size, keys.toSet().size)
        assertEquals(5, t.cursor)
    }

    @Test
    fun `full snapshot drops cache seed`() {
        val t = ChatTranscript()
        t.seedFromCache(listOf(item(1, "u1"), item(2, "m0.0")), cachedCursor = 2)
        assertTrue(t.hasSeed)

        t.applySnapshot(
            events = listOf(event(9, "user/message", buildJsonObject {
                put("source", buildJsonObject { put("kind", "user") })
                put("blocks", kotlinx.serialization.json.buildJsonArray {
                    add(buildJsonObject { put("type", "text"); put("text", "fresh") })
                })
            })),
            newCursor = 9,
            hasMore = false,
            cwd = "/w",
            isResync = false,   // 完整同步：丢弃底座
        )

        assertFalse(t.hasSeed)
        assertEquals(listOf(9), t.items().map { it.seq }.filter { it >= 0 })
    }

    @Test
    fun `seed sets cursor so up-to-date check works`() {
        val t = ChatTranscript()
        t.seedFromCache(listOf(item(1, "a"), item(7, "b")), cachedCursor = 7)
        assertEquals(7, t.cursor)
    }

    @Test
    fun `duplicate seq prefers live item`() {
        val t = ChatTranscript()
        // 缓存里 seq=4 是一条完成态工具
        t.seedFromCache(
            listOf(ChatItem(
                kind = Kind.Tool, seq = 4, key = "tcall1", text = "cached",
                tool = ChatTranscript.ToolInfo("call1", "bash", "ls"),
                toolStatus = ChatTranscript.ToolStatus.SUCCEEDED,
            )),
            cachedCursor = 4,
        )
        // 远端同 seq 给出不同文本 → 应以远端为准
        t.applySnapshot(
            events = listOf(event(4, "tool/result", buildJsonObject {
                put("message", buildJsonObject {
                    put("toolCallId", "call1")
                    put("blocks", kotlinx.serialization.json.buildJsonArray {
                        add(buildJsonObject { put("type", "text"); put("text", "fresh-output") })
                    })
                })
            })),
            newCursor = 4,
            hasMore = false,
            cwd = "/w",
            isResync = true,
        )
        val toolItems = t.items().filter { it.seq == 4 }
        assertEquals(1, toolItems.size)
        assertEquals("fresh-output", toolItems.first().toolResult)
    }

    /**
     * 切换会话必须彻底重置 reducer。
     * 回归用例：旧实现只 dropSeed，log 里上一会话的事件会混进新会话（会话内容串乱）。
     */
    @Test
    fun `reset clears previous session events`() {
        val t = ChatTranscript()
        t.applySnapshot(
            events = listOf(
                event(1, "user/message", buildJsonObject {
                    put("source", buildJsonObject { put("kind", "user") })
                    put("blocks", kotlinx.serialization.json.buildJsonArray {
                        add(buildJsonObject { put("type", "text"); put("text", "old-session") })
                    })
                }),
                event(2, "assistant/message", buildJsonObject {
                    put("turn", 0); put("step", 0)
                    put("message", buildJsonObject {
                        put("blocks", kotlinx.serialization.json.buildJsonArray {
                            add(buildJsonObject { put("type", "text"); put("text", "old-reply") })
                        })
                    })
                }),
            ),
            newCursor = 2,
            hasMore = false,
            cwd = "/old",
            isResync = false,
        )
        t.seedFromCache(listOf(item(1, "u1")), cachedCursor = 1)
        assertEquals(2, t.items().size)

        t.reset()

        // 全部清空：没有残留事件、没有缓存底座、游标归位
        assertEquals(0, t.items().size)
        assertEquals(-1, t.cursor)
        assertEquals("", t.headerCwd)
        assertFalse(t.hasSeed)

        // 新会话只有自己的内容
        t.applySnapshot(
            events = listOf(event(1, "user/message", buildJsonObject {
                put("source", buildJsonObject { put("kind", "user") })
                put("blocks", kotlinx.serialization.json.buildJsonArray {
                    add(buildJsonObject { put("type", "text"); put("text", "new-session") })
                })
            })),
            newCursor = 1,
            hasMore = false,
            cwd = "/new",
            isResync = false,
        )
        val items = t.items()
        assertEquals(1, items.size)
        assertEquals("new-session", items.first().text)
        assertEquals("/new", t.headerCwd)
    }

    /**
     * 跨增量边界的工具状态刷新：
     * 缓存底座（seq=10）里是 RUNNING 的 tool/call（含工具名 bash 与参数 ls -la），
     * 重连增量窗口只收到 seq=11 的 tool/result（不含工具名与参数）。
     * 合并后必须：
     * 1. 只保留一条工具项（不因 seq 不同而重复，也不因 seenKeys 顺序而丢弃新状态）；
     * 2. 状态更新为 SUCCEEDED，结果更新为最新输出；
     * 3. 保留缓存底座里的真实工具名 "bash" 与参数 "ls -la"，以及原始位置 seq=10。
     */
    @Test
    fun `cross boundary tool result updates cached running tool without losing name or args`() {
        val t = ChatTranscript()
        t.seedFromCache(
            listOf(
                item(9, "u9", "run ls", Kind.User),
                ChatItem(
                    kind = Kind.Tool,
                    seq = 10,
                    key = "tcall_99",
                    tool = ChatTranscript.ToolInfo("call_99", "bash", """{"command":"ls -la"}"""),
                    toolStatus = ChatTranscript.ToolStatus.RUNNING,
                ),
            ),
            cachedCursor = 10,
            cachedCwd = "/workspace/demo",
        )
        assertEquals("/workspace/demo", t.headerCwd)
        assertEquals(10, t.seedCursor)

        // 重连后增量只拉到 seq=11 的 tool/result
        t.applySnapshot(
            events = listOf(
                event(11, "tool/result", buildJsonObject {
                    put("message", buildJsonObject {
                        put("toolCallId", "call_99")
                        put("blocks", kotlinx.serialization.json.buildJsonArray {
                            add(buildJsonObject { put("type", "text"); put("text", "total 16\ndrwxr-xr-x") })
                        })
                    })
                }),
            ),
            newCursor = 11,
            hasMore = false,
            cwd = "/workspace/demo",
            isResync = true,
        )

        val tools = t.items().filter { it.kind == Kind.Tool }
        assertEquals("不应出现重复工具行", 1, tools.size)
        val mergedTool = tools.first()
        assertEquals(10, mergedTool.seq)
        assertEquals(ChatTranscript.ToolStatus.SUCCEEDED, mergedTool.toolStatus)
        assertEquals("total 16\ndrwxr-xr-x", mergedTool.toolResult)
        assertEquals("bash", mergedTool.tool?.name)
        assertEquals("""{"command":"ls -la"}""", mergedTool.tool?.arguments)
    }

    @Test
    fun `poisoned optimistic item in cache never pins a dead duplicate at the bottom`() {
        val t = ChatTranscript()
        // 复现现场：旧版 saveCache 把 mergedItems() 里 seq=Int.MAX_VALUE、key="opt-..." 的乐观气泡写进缓存，
        // 磁盘反序列化后 optimistic=false；重开会话后真实 user/message（seq=10, key="u:req-1"）无法与它归并，
        // 导致该假气泡永远钉在最底部，后续所有新消息都被压在它上方，只有流式草稿临时出现在它下方。
        t.seedFromCache(
            listOf(
                ChatItem(
                    kind = Kind.User,
                    seq = 10,
                    key = "u:req-1",
                    text = "查看当前 agent 回复内容",
                    images = 1,
                    rpcId = "req-1",
                ),
                item(11, "m1.0", "收到，正在排查"),
                ChatItem(
                    kind = Kind.User,
                    seq = Int.MAX_VALUE,
                    key = "opt-dead-uuid",
                    text = "查看当前 agent 回复内容",
                    images = 1,
                    optimistic = false, // 模拟磁盘缓存反序列化后丢失 optimistic 标记
                    rpcId = "req-1",
                ),
                ChatItem(
                    kind = Kind.Notice,
                    seq = Int.MAX_VALUE,
                    key = "opt-fail-uuid",
                    text = "⚠ 发送失败：timeout",
                    optimistic = false,
                ),
            ),
            cachedCursor = 11,
        )

        // 增量同步进来真实消息与后续新一轮消息
        t.applySnapshot(
            events = listOf(
                event(10, "user/message", buildJsonObject {
                    put("source", buildJsonObject { put("kind", "user"); put("rpcId", "req-1") })
                    put("blocks", kotlinx.serialization.json.buildJsonArray {
                        add(buildJsonObject { put("type", "text"); put("text", "查看当前 agent 回复内容") })
                    })
                }),
                event(12, "user/message", buildJsonObject {
                    put("source", buildJsonObject { put("kind", "user"); put("rpcId", "req-2") })
                    put("blocks", kotlinx.serialization.json.buildJsonArray {
                        add(buildJsonObject { put("type", "text"); put("text", "下一条新消息") })
                    })
                }),
            ),
            newCursor = 12,
            hasMore = false,
            cwd = "/w",
            isResync = true,
        )

        val items = t.items()
        assertFalse(
            "缓存中残余的 opt- 死消息不应出现在渲染列表",
            items.any { it.key.startsWith("opt-") || it.seq == Int.MAX_VALUE },
        )
        val req1Users = items.filter { it.kind == Kind.User && it.text == "查看当前 agent 回复内容" }
        assertEquals("同一条用户消息只能显示一次", 1, req1Users.size)
        assertEquals("最新消息应位于列表最末尾，而不是被死消息压在上方", "下一条新消息", items.last().text)
    }

    @Test
    fun `mergeById deduplicates legacy cached user row with live row sharing rpcId`() {
        val t = ChatTranscript()
        t.seedFromCache(
            listOf(
                ChatItem(
                    kind = Kind.User,
                    seq = 10,
                    key = "u10",
                    text = "继续",
                    rpcId = "req-legacy",
                ),
            ),
            cachedCursor = 10,
        )
        t.applySnapshot(
            events = listOf(
                event(12, "user/message", buildJsonObject {
                    put("source", buildJsonObject { put("kind", "user"); put("rpcId", "req-legacy") })
                    put("blocks", kotlinx.serialization.json.buildJsonArray {
                        add(buildJsonObject { put("type", "text"); put("text", "继续") })
                    })
                }),
            ),
            newCursor = 12,
            hasMore = false,
            cwd = "/w",
            isResync = true,
        )
        val users = t.items().filter { it.kind == Kind.User }
        assertEquals("相同 rpcId 的缓存行与实时行应归并为一条", 1, users.size)
    }

    @Test
    fun `dsh auto resolve snippet covers desktop client and shell profiles`() {
        val script = com.dsh.remote.ssh.SshSession.buildDshResolveSnippet("DSHAPP")
        assertTrue(
            "应包含 macOS DeepSeek Harness.app 客户端内置路径",
            script.contains("\"/Applications/DeepSeek Harness.app/Contents/Resources/runtime/cli/bin/dsh\"")
        )
        assertTrue(
            "应包含 Spotlight mdfind 兜底检索",
            script.contains("mdfind \"kMDItemFSName == 'DeepSeek Harness.app'\"")
        )
        assertTrue(
            "应加载用户 zsh/bash profile",
            script.contains(".zprofile") && script.contains(".zshrc")
        )
    }
}
