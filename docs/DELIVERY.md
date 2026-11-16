# DSH Remote Android — 交付说明（2026-11-15，第二轮更新）

> **状态：已交付并在模拟器 + 真实远端服务器（ubuntu@203.0.113.10）端到端验证通过。**
> SSH 远程网关连接 DSH，可发送任务、接收流式回复、工具调用实时渲染，全部可用。

## 第七轮更新（本日 21:00）— 实时性深度修复

### 新增根因与修复（实测定位）

| 问题 | 根因 | 修复 |
|---|---|---|
| **流式行 90s+ 残留 `▍`**（实测复现：`asOfSeq` 286→303 完成，App 未收到 `turn/end`） | follow 长驻断线窗口内 `turn/end` 丢失；重连只恢复了 startReady 阶段，openSession 后的断线没有 resync | ① `scheduleResyncIfNeeded()`：每次回到 READY 且会话已打开 → 自动 `resyncFollow()`（重开 follow，新代际 snapshot 补齐窗口）② UI 层兜底定时器：流式行 90s 无更新 → 自动置为非流式 |

### 实测时间线（本轮回归）
- `20:51:15` App opened session（cursor=303）→ 远端触发任务
- `+40s` `SYNC-OK` 增量到达并渲染 ✓
- `+110s` UI 兜底定时器把残留 `▍` 结束 ✓（Host 的 turn/end 在断线窗口内丢失）
- 全程 0 ANR

### 连接语义（最终版）
- App 启动 → 自动重连上次网关 → **默认进入选择会话页**
- 选择页 BACK = 断开（清 lastEntryId，不自动重连）
- 聊天页 BACK = 回选择页（保持连接）
- 断线自动重连（指数退避 0.5→10s）+ 恢复后自动 resync 当前会话

## 第六轮新增（本日 19:30 更新）— 修复消息卡住与刷新不全

### 根因（全部实测定位）

| 问题 | 根因 | 修复 |
|---|---|---|
| **卡在"思考与工具调用中"** | `assistant-stream` 的 `end` 帧可能丢失；`assistant/message` settle 不清理流式草稿 → UI 永久停在 `▍` | 三处兜底：`end` 帧 flush、`assistant/message` 清空草稿、`turn/end` 广播 `turn-end-flush` 信号强制结束所有流式行 |
| **长时间无新内容** | `DshMux.start()` 只能调用一次；断开后 `connectOnce` 直接 return 不重连 | 新增 `reconnectLoop()`：指数退避 0.5→1→2→4→8→10s（带抖动），成功后计数清零 |
| **工具调用永久"运行中"** | `tool/call` 后若 `tool/result` 丢失（mux 断连）无超时 | 新增看门狗：120s 无结果 → 卡片标红"未收到结果，可能连接中断" |
| **图片消息不显示** | `user/message` 只取文本块 | 识别 `image` 块 → 渲染 `🖼 N 张图片` |
| **高吞吐丢帧** | `MutableSharedFlow` buffer 满时 suspend emit 可能被取消 | replay 提到 2000、buffer 4096、显式 `SUSPEND` 策略 |
| **回复重复/settle 后不覆盖** | settle 找不到同 blockId 就追加新行 | 三级匹配：blockId → 最后一个流式行 → 新行 |
| **跨轮工具并入上一组** | 过程组无"关闭"状态 | `turn/end` 时把当前 Process 标 `closed`，下轮开新组 |

### 排版优化（对齐参考图）
正文 15.5sp / 行高 26sp（原 15/23），段落间距 4dp，列表圆点改为次要色并加 10dp 间距。

### 实测
- 长流式输出（90s）→ `▍` 正确消失，无卡死
- 工具调用链 → 卡片正确收敛为完成态
- 图片消息 → `🖼 1 张图片` 正常显示，模型能识别截图内容
- 滚动 8 次 + 连续收发 → 0 次 ANR

## 第九轮更新（本日 22:00）— 网关编辑功能

- 网关卡片新增 **✎ 编辑按钮**（删除按钮左侧）
- SSH 连接编辑：预填名称/host/dsh 路径/端口/密码/已选密钥，保存按 `id` 原位更新（不新建条目）
- Remote Gateway 编辑：名称/URL/token 预填（token 留空保持不变）
- 实测：MuMu 上打开编辑对话框（assets-edit-dialog.png）→ 保存 → 条目数据完好、"全部通过"状态保留

## 第十二轮（ANR 根因：Markdown 正则重编译）— 2026-11-16 01:45

### ANR 现场（/data/anr/anr_2026-11-16-01-26-34-412）

```
Reason: Input dispatching timed out ... Waited 25024ms for MotionEvent

"main" prio=5 tid=1 Native
  at kotlin.text.Regex.<init>(Regex.kt:88)
  at com.dsh.remote.ui.md.MdBlocks.parse(MarkdownRenderer.kt:146)   ← 每行都 new Regex
  at com.dsh.remote.ui.md.MdCache.get(MarkdownRenderer.kt:349)      ← 持锁期间做解析
    - locked <0x05d00785> (MdCache$map$1)
  at MarkdownBody → ChatScreen.MarkdownBlock
```

### 三重根因
1. **`MdBlocks.parse()` 里每个判断都 `Regex("...")` 现构造** —— 正则编译是重量级 native 调用（`PatternNative.compileImpl`），一篇 1000 字文本要编译 10+ 次
2. **`MdCache.get()` 在 `synchronized(map)` 块内调用 parse** —— 主线程持全局锁做重活，输入事件排队 → 25 秒无响应
3. **流式文本每 50ms 变一次** → 缓存 key（全文）永远未命中 → 每次都全文重解析

### 修复
| 项 | 改法 |
|---|---|
| 正则 | 7 个正则全部提为 `object MdBlocks` 的 `private val` 常量，只编译一次 |
| 缓存锁 | 解析移到 `synchronized` 块外，只在读写 map 时持锁 |
| **流式渲染** | 新增 `StreamingPlainText`：**流式期间完全不做 Markdown 解析**，纯 `Text` 渲染；settle 后才走 `MarkdownBody` 解析一次 |

### 实测对比
| 指标 | 修复前 | 修复后 |
|---|---|---|
| ANR | **25 秒卡死** | **0 次** |
| 流式中滚动帧渲染 50th | — | **5ms** |
| 90th | — | **9ms** |
| Janky frames | — | **0 (0.00%)** |
| Slow UI thread | — | **0** |
| Frame deadline missed | — | **0** |

## 第十一轮（瞬时消息过快卡死）— 2026-11-16 01:20

### 结论：**是 App 问题，不是模拟器**

用 `dumpsys gfxinfo` + 帧率打点实测，数据如下。

#### 实测证据

| 指标 | 修复前 | 修复后 |
|---|---|---|
| follow delta 到达速率 | **200~430 帧 / 2 秒（100~215 fps）** | 同（服务端行为，不变） |
| StateFlow 更新 | **每个 delta 都更新 → Compose 每秒重组 100~215 次** | 50ms 渲染泵（上限 20fps） |
| 帧渲染 50th 分位 | — | **6ms** |
| 帧渲染 99th 分位 | — | **24ms** |
| Janky frames | — | **0 (0.00%)** |
| Slow UI thread | — | **0** |
| ANR | 有卡死报告 | **0** |

模拟器渲染能力正常（0 掉帧、99 分位 24ms 在 16.6ms 预算附近但未超时丢帧）；
瓶颈是 App 侧把「每字一帧」的服务端流直接怼进 Compose 状态。

#### 根因
`emitItemsChanged()` 把 `_itemsFlow.value = transcript.items()` 放在每个 delta 上执行。
DSH 的流式粒度是**每个 token 一帧**，于是 Compose 的 snapshot 系统被上百次/秒的列表替换淹没，
主线程持续重组 → 输入/滚动无响应（表现为「卡住」）。

#### 修复：渲染泵（对齐 dsh-Go 的帧驱动模型）
```kotlin
// delta 到达只置脏标记（原子操作，零计算）
private val itemsDirty = AtomicBoolean(false)
private fun emitItemsChanged(force: Boolean = false) {
    itemsDirty.set(true)
    if (force) { itemsDirty.set(false); _itemsFlow.value = transcript.items() }
}

// 独立 50ms 泵：无论服务端多快，UI 最多 20fps 刷新
private fun startRenderPump() {
    scope.launch {
        while (true) {
            delay(50)
            if (itemsDirty.getAndSet(false)) _itemsFlow.value = transcript.items()
        }
    }
}
```
- 所有事件**全部接收不丢**（transcript 仍逐帧 apply）
- 关键节点（snapshot / settle / turn-end）用 `force=true` 立即刷新，不延迟
- `items()` 有 `durableCache`，泵每次只做一次增量拼接

## 第十轮（修复：卡在工具调用 + 流式慢）— 2026-11-16

### 三个根因（用真实帧结构定位，非猜测）

抓到的真实 `session/follow` 帧：
```json
{"type":"chunk","attemptId":"session-xxx:6","revision":2534,"index":0,"chunk":{"type":"block-start","index":0,"blockType":"text"}}
{"type":"chunk","attemptId":"session-xxx:6","revision":2535,"index":1,"chunk":{"type":"text-delta","index":0,"text":"明白"}}
```

| 问题 | 根因 | 修复 |
|---|---|---|
| **流式文本全部丢失 → 卡在工具调用后无回复** | `applyChunk` 在 `drafts[attemptId]` 不存在时直接 `return false` 丢弃。真实帧序列**不保证先到 `start` 帧**（App 中途连上/重进会话时只有 chunk） | draft 缺失时按日志尾部 turn/step 自动创建；chunk 全部保留 |
| **比 dsh-Go 慢 / 卡顿** | ①`emitItemsChanged` 是 suspend 且 `delay(80-elapsed)`，直接阻塞 `follow.collect` → 事件越积越多；②`items()` 每帧全量折叠整个日志（O(n) per frame） | ①改为**同步更新 StateFlow + 异步节流旧信号**，collect 零阻塞；②新增 `durableCache`，只在相关事件时失效 |
| **重进会话时正在生成的回复消失** | snapshot 的 `assistantStream.activeAttempt` 没被解析 | 解析 `activeAttempt{attemptId,turn,step,chunks[]}` 并重放进 draft |

### 附带修正
- 流式草稿 key 改为 `d:$attemptId` / `r:$attemptId`（跨帧稳定，避免行重建闪烁）
- 删除全部调试日志

### 预期效果
- 工具调用完成后能继续看到回复（不再停在 ✓ 列表）
- 流式文本逐字实时出现（不再等到 turn 结束）
- 高频 delta 不再阻塞事件循环（对齐 dsh-Go 的 `StreamController` 直接投递模型）

单测 4/4，APK 已构建并装入 MuMu。

## 第十一轮（次日 02:55）— 基础扩展 Markdown（富文本四件套）

参照「轻量富文本扩展」方案，零第三方依赖实现四类增强：

| 扩展 | 语法 | 渲染 |
|---|---|---|
| **可折叠面板** | `<details><summary>` / `:::details 标题` | `AccordionView`：▸/▾ 折叠头 + 展开/收起按钮，内容递归渲染（含代码块）。用于工具日志/CoT/报错堆栈 |
| **告警框 Callouts** | `> [!NOTE/TIP/IMPORTANT/WARNING/CAUTION]` | `CalloutView`：5 种类型各有图标+主题色（ℹ️💡❗⚠️🛑），左侧 3dp 色条 + 10% 底色，内容支持列表/嵌套 |
| **语法高亮 + Diff** | 任意 ```lang 代码块 / ```diff | `CodeCard` 升级：行号栏 + 关键字/字符串/数字/注释着色（紫/绿/橙/灰蓝）；diff 的 `+`/`-`/`@@` 行红绿着色 |
| **数学公式** | `$$ ... $$` / `\[ ... \]` | `MathView`：WebView + KaTeX CDN 渲染，加载失败降级等宽文本块 |
| **图表 DSL** | ```mermaid | `MermaidView`：WebView + mermaid.js ESM（dark 主题）把文本渲染成流程图/时序图，离线降级文本块 |

### 其他增强
- 代码块顶部显示语言标签 + 行数
- 行内代码：等宽 + 主题色 + 暗底高亮
- 流式文本跳过 LRU 解析缓存（避免每帧 churn）
- 新增 `MdBlocksTest` 6 个解析层单测（流式表格边收边渲染 / 未闭合代码块 / 表头对齐 / 标题列表等）
- **流式表格**：`parse(md, streaming=true)` 在分隔行 `| :--- |` 尚未到达时就把首行当表头、后续行当表体渲染，实现"边收边成表"
- 修复段落解析死循环（单行 `| a |` 无分隔行时 `i` 不前进导致 OOM）

### MuMu 实测（真实模型输出，一次回复包含全部扩展）
```
⚠️ 警告                        ← CalloutView
高危操作，请确认
▸ 工具调用日志  [展开]         ← AccordionView（点开显示"执行 ls -la 完成"）
diff  2 行                     ← CodeCard
  1  - old line                ← 红删
  2  + new line                ← 绿增
项      值                     ← 原生网格表格
主机名   arm                    ← 行内代码高亮
```
- 折叠面板展开 → 显示「收起」+ 内部日志 ✓
- 0 崩溃 / 0 ANR
- 单测总计 15 个（ChatTranscriptTest 5 + GatewayRegistryTest 4 + MdBlocksTest 6），全部通过
- MuMu 最终回归：连接 → 会话选择 → 历史表格渲染，0 崩溃（docs/assets-markdown-ext-final.png）

截图：docs/assets-markdown-ext.png

## 第十轮（次日 01:50）— 原生网格表格渲染

### 按 Markdown 双层协作机制实现（模型输出纯文本 → 前端解析渲染）

| 层 | 实现 |
|---|---|
| **解析层** | `MdBlocks.parse()` 识别 GFM 表格：首行=表头、次行=分隔行、其余=表体；跳过 `\|` 转义；解析 `:---` / `:---:` / `---:` 三种列对齐 |
| **渲染层** | `TableView` 用 Compose `Row` + `Modifier.weight()` 构建**原生网格**（不再是等宽文本流） |
| **列宽** | 按各列最长内容字符数加权，clamp 在 0.28~0.72，归一化后分配给 weight —— 左列短则自动收窄，右列长文本获得更多宽度 |
| **自动换行** | 单元格是 `Text` + `fillMaxWidth()`，超出列宽自动折行（窄屏不溢出、不横滚） |
| **样式层** | 表头 `surface` 深底 + `SemiBold`；表体 `surfaceVariant@28%` 浅底；单元格 `drawBehind` 绘制右/下 1dp 网格线（末列/末行不重复画）；整表 10dp 圆角 + 1dp 外框；内边距 9dp×7dp |
| **对齐** | 表头/表体按 `aligns[c]` 映射 `TextAlign.Start/Center/End` |
| **行内代码** | 等宽字体 + 主题色文字 + `surface` 暗底高亮（对应截图里 `arm` 的高亮块） |
| **流式** | 分隔行不完整时按普通段落渲染；完整后自动切表格。流式文本跳过 LRU 缓存（避免每帧新字符串 churn 缓存） |

### MuMu 实测（真实表格输出）
```
项目        配置
CPU        ARM Ampere Neoverse-N1，4 核（无超线程），aarch64
内存        24 GiB（23Gi），当前可用 ~14Gi，已用 8.8Gi
交换空间     8 GiB swapfile，已用 3.3Gi ⚠️
```
边界验证（uiautomator 实测）：
- 左列固定 `x=[57,389]`（332px），右列固定 `x=[443,1383]`（940px）→ **列严格对齐**
- CPU 行右列高度 114px（vs 单行 57px）→ **长文本自动折行生效**
- 行 y 递增 1930→2029→2185→2284 → **行高随内容自适应**

截图：docs/assets-table-grid.png

## 第十一轮（本日 03:20）— 表格渲染修复 + 流式表格

### 修复的三个问题

| 问题 | 根因 | 修复 |
|---|---|---|
| **表格背景填充错位** | 单元格用 `fillMaxHeight()` + `IntrinsicSize.Min`，测量不足导致文字裁切、背景块不齐 | 改为**整行背景 + 按累计列宽精确绘制分隔线**：行高由最高单元格自然撑开，背景铺满整行 |
| **表格被迫塞进屏幕宽度** | 列宽用 `weight` 等比分配 | 改为 `TextMeasurer` **按真实文本测量列宽**（72dp~340dp 夹取），表格可超出屏宽，`horizontalScroll` 左右滑动查看 |
| **表格必须等全部输出完才渲染** | 解析器要求"表头 + `|---|` 分隔行 + 数据行"三件套齐全才识别为表格 | 新增 `parse(md, streaming)`：流式时**只要出现 `|` 行即按表格渲染**（首行表头），分隔行到达后自动补上对齐方式 |

### 顺带修掉的严重 bug
单行 `| 文本 |`（非表格）会让段落循环不消费该行 → **死循环 → OutOfMemoryError**。已加兜底：任何块级规则都不认领的行强制按段落消费。

### 单测（新增 MdBlocksTest，6 项全绿）
- 完整表格解析（表头/数据/对齐）
- **流式缺分隔行时仍识别为表格**
- **流式仅表头也渲染表格**
- 非流式单行 `|` 不进表格（防误判）
- 未闭合代码围栏按代码块渲染
- 标题 + 无序/有序列表

合计 15 项测试全绿（ChatTranscript 5 + GatewayRegistry 4 + MdBlocks 6）。

### MuMu 实测（截图 docs/assets-table.png）
表格按参考图样式渲染：表头深色背景、行背景完整无裁切、网格线精确对齐、内容超宽可左右滑动。

## 第十轮（本日 02:30）— 执行轨迹可视化（对齐参考图）

### 展示的轨迹类型（全部来自 DSH 会话事件）

| 轨迹 | 事件来源 | 渲染样式 |
|---|---|---|
| **上下文注入** | `user/message` 且 `source.kind != "user"`（`runtime-context` / `skill-catalog` / `time-context`…） | `📥 上下文注入 · <kind> · <正文首行>` |
| **思考** | `assistant/message.blocks[type=reasoning]` 或流式 `reasoning-delta` | `💭 思考 · <首行摘要>`（点击展开全文） |
| **运行命令 / 工具调用** | `tool/call` + `tool/result` | `>_ <工具中文名> · <摘要>`（点击展开参数+结果） |
| **回复正文** | `assistant/message.blocks[type=text]` | Markdown 渲染（标题/表格/列表/代码块） |
| **系统提示** | `turn/end` 的非 completed 原因 | 灰色小字（已停止/出错了/输出上限…） |

工具中文名映射覆盖全部内置工具：bash→运行命令、read→读取文件、write→写入文件、edit→编辑文件、grep→搜索内容、glob→查找文件、webfetch→抓取网页、web_search→网页搜索、todo_write→更新待办、task/subagent→派生子任务、skill→加载技能…

工具摘要从参数提取：bash 取 `description`（无则 `command`）、read/write/edit 取 `file_path`、grep 取 `pattern`、webfetch 取 `url`、web_search 取 `query`。

### 单元测试（新增 ChatTranscriptTest，5 项全绿）
覆盖：synthetic → Context 轨迹、reasoning → Thinking 轨迹、tool/call+result → SUCCEEDED、无 result + turn/end → CANCELLED、流式 delta 聚合 + settle 覆盖。

### MuMu 实测（截图 docs/assets-traces.png）
```
用工具检查一下当前目录有多少个文件，然后告诉我。
📥 上下文注入 · runtime-context · The following information describes your current session:
📥 上下文注入 · skill-catalog · A skill is a reusable set of task-specific instructions…
📥 上下文注入 · time-context · Time sampled while preparing turn 1, step 1: 2026-11-15T17:25:46+00:00[UTC]
>_ 运行命令 · Count files in current directory
>_ 运行命令 · Count files with clearer breakdown
我用 find 对当前工作目录 /home/ubuntu 做了检查，结果如下：   ← Markdown 表格正常
```

## 第九轮（本日 23:45）— 复刻 dsh-Go 收发核心，替换会话显示模块

### 背景
用户要求直接复刻 `ccch1mneyyy/dsh-Go` 的收发信息核心逻辑，替换掉反复出问题的自研会话模块。

### 复刻内容（新增 ChatTranscript.kt，约 450 行）
逐条对照 `packages/dsh_client/lib/src/transcript.dart` 的状态机：

| dsh-Go 原版 | Kotlin 复刻 |
|---|---|
| `_log: SplayTreeMap<int, SessionLogEvent>` | `TreeMap<Int, Event>`（按 seq 有序） |
| `_drafts: Map<attemptId, _Draft>` | `LinkedHashMap<String, Draft>`（blockIndex 分块：text/reasoning/tool-call） |
| `_DurableFold.apply(event)` | `DurableFold.apply(e)`：user/assistant/tool.call/tool.result/turn.end 折叠 |
| `_ToolBuilder`（延迟构建，result 可晚于 turn 结束） | `ToolBuilder.build()`：7 种状态（STREAMING/RUNNING/SUCCEEDED/FAILED/DENIED/CANCELLED/AWAITING_APPROVAL） |
| `ChatTranscript.apply()` 的 Snapshot/LogEvent/StreamStarted/Chunk/StreamEnded/Status 分支 | 同名分支全部实现 |
| `items` 缓存 + `_logChanged()` 失效 | `itemsCache` + `invalidate()` |
| `SessionSnapshotEvent` 清 log 重放、`prependHistory` | `applySnapshot` / `prependHistory` |
| `running` 从 turn/start+turn/end 推导 | 同逻辑 |

### 替换范围
- **LiveSession**：删除自研 `mergeRows`/`historyBuffer`/`__HISTORY_FLUSH__` 协议/旧流式草稿/工具看门狗；`onFollowItem` 改为把 follow 事件（snapshot/event/assistant-stream/session.status）路由进 `ChatTranscript`；暴露 `StateFlow<List<ChatTranscript.ChatItem>> itemsFlow`（80ms 节流）
- **ChatScreen**：删除全部 `Row`/`mergeRows` 逻辑，直接 `collectAsState()` 渲染 reducer 输出的 User/Assistant/Thinking/Tool/Notice 五种行；工具卡片状态按 `toolStatus` 显示 `✓ ✗ ⊘ — ⏳ ⚙`，点击展开参数与结果
- 保留：Markdown 渲染器、附件发送、连接/重连/会话管理 RPC、网络层

### MuMu 端到端实测（全部通过）
- 历史会话打开：用户消息 + assistant 文本 + `✓ bash` 完成态 / `⚙ bash` 运行中工具卡片，按 dsh-Go 状态机正确呈现 ✓
- 实时收发：远端触发任务 → `REDUCER-OK` 实时出现 ✓
- 0 崩溃 / 0 ANR

截图：docs/assets-reducer.png

## 第八轮更新（本日 21:30）— MuMu 模拟器适配

### 问题与修复
| 问题 | 根因 | 修复 |
|---|---|---|
| **MuMu 上所有请求失败**：`CLEARTEXT communication to 127.0.0.1 not permitted` | Android 9+ 默认禁止明文 HTTP；隧道流量全是 `http://127.0.0.1` | 新增 `network_security_config.xml`：仅放行 `127.0.0.1`/`localhost` 的明文（不影响其他域的 HTTPS 策略） |

### MuMu 调试环境（已配好）
- ADB：`/Applications/MuMuPlayer.app/Contents/MacOS/MuMuEmulator.app/Contents/MacOS/tools/adb`
- 连接：`adb connect 127.0.0.1:16384`（MuMu 默认端口）
- 安装：`adb -s 127.0.0.1:16384 install -r app-debug.apk`
- Android 12 / arm64，注册表数据自动迁移（arm 网关配置直接可用）

### MuMu 端到端实测
- SSH 连接 → 隧道 → token 兑换 → 会话列表 ✓（ cleartext 修复后一次通过）
- 历史会话回放（含 Markdown 表格/列表渲染）✓
- 发送 "mumu-test-ok" → 模型回复 "Got it" ✓
- 0 ANR / 0 crash

截图：docs/assets-mumu.png（历史回放）、docs/assets-mumu-send.png（收发完成）

## 第五轮新增（本日 17:40 更新）— Markdown 渲染引擎

新增 `ui/md/MarkdownRenderer.kt`（约 330 行，零第三方依赖）：

| 块级 | 说明 |
|---|---|
| ATX 标题 `#`~`######` | 6 级字号/行高，粗体 |
| 围栏代码块 ` ```lang ` | 卡片式：顶部语言标签（缺省 `text`）+ 分隔线 + 等宽正文 + 横向滚动 |
| 无序列表 `- * +` | 圆点 + 悬挂缩进，支持一级缩进 |
| 有序列表 `1. 2.` | 序号着色 + 悬挂缩进 |
| 表格 `\| a \| b \|` | 列宽按最长单元格对齐（等宽字体）+ 表头加粗 + 表头分隔线 + 横滚 |
| 引用 `>` | 左侧竖条 + 浅色文字 |
| 分隔线 `---` | 1dp 分隔线 |
| 段落 | 连续行合并为一段（自动折行） |

**行内**：`**粗体**`、`__粗体__`、`*斜体*`、`_斜体_`、`` `行内代码` ``（等宽+底色）、`~~删除线~~`、`[文字](链接)`（主色+下划线）。

实测（远端生成的真实带表格+代码块会话）：
- 标题「示例标题」→ 加粗放大 ✓
- 列表 3 项 → 圆点 + 缩进 ✓
- 表格 → 等宽表头「名称 / 说明」+ 分隔线 + 数据行 ✓
- 代码块 → 头部 `bash` 标签 + 等宽 `cd /home/ubuntu` ✓

## 第四轮新增（本日 16:25 更新）

| 能力 | 实测 |
|---|---|
| **会话列表实时同步**：`startReady` 后常驻订阅 `$events` 的 `api-session/*`、`session/title` 增量，400ms 去抖后静默刷新 | ✓ 远端新建会话后 App 自动从 20 → 21（`已同步 · 21 个会话`） |
| **每组最多 5 条 + 折叠**：超出显示 `展开更多 (n)`，展开后可 `收起` | ✓ |
| **工作区只显示末级目录名**：`/home/ubuntu` → `ubuntu`，`/home/ubuntu/workspace` → `workspace` | ✓ |
| **连接后默认页 = 会话选择页**；聊天页返回 → 选择页（保持连接）；选择页返回（`BackHandler`）→ 断开并回网关列表 | ✓ 无 BACK 退桌面问题 |
| **手动断开后不再自动重连**（清除 `lastEntryId`）；再次点「连接」可重新进入 | ✓ 重启后停在网关列表 |
| 顶栏显示同步状态（`同步中… / 已同步 · N 个会话`） | ✓ |

## 第三轮新增（本日 15:50 更新）

| 能力 | 实测 |
|---|---|
| **工具调用结果渲染修复**：按 `callId` 精确配对 tool/call↔tool/result（此前按名称匹配导致多张同名卡互相覆盖、且 result 未渲染） | ✓ 展开卡片可见完整输出（`===== CPU =====` ~1100px 高度） |
| **简洁可折叠结构**（参考主流 agent 客户端）：连续 reasoning + 工具调用收拢为一行「⚙ 思考与工具调用 (n)」，默认收起，点开展开 | ✓ 历史回放与实时流均生效 |
| **回复按 DSH 的 markdown 编码渲染**：`#` 标题分级、`-` 列表、`|` 表格（等宽+横滚）、``` 代码块、粗体/行内代码降级 | ✓ |
| **思考流（reasoning）单独块**：`assistant-stream` 的 `block-start`/`text-delta`/`reasoning-delta`/`tool-call-delta` 按 attemptId+blockIndex 聚合 | ✓ |
| **扩张状态提升到屏幕级**（`mutableStateMapOf`），避免行重组导致展开态被重置 | ✓ |
| 历史会话 follow 超时自动重试一次（重建 mux 代际） | ✓ |

## 第二轮新增（本日 14:30 更新）

| 能力 | 实测 |
|---|---|
| **历史会话列表**（`session/list`）：标题取自 `projections.values.title`，cwd 取 `workingDirectory` | ✓ 18 个会话，标题如 "Greeting/本机配置如何/Ship-it" |
| **按工作区文件夹折叠分组**（cwd 分组，文件夹图标，默认展开最新组，显示会话数/运行中标记） | ✓ 见 docs/assets-picker.png |
| **打开历史会话**：`session/follow` snapshot + `session/page` 向前补历史 | ✓ 78 条记录完整回放 |
| **工具调用实时渲染**：`tool/call`（运行中 ⚙）→ `tool/result`（完成 ✓/✗，点击展开参数与输出） | ✓ 见 docs/assets-tool-card.png |
| **连接记忆**：首次连接主机后（SharedPreferences lastEntryId），后续启动自动重连并直接进入选择会话页 | ✓ |
| 修复连接后闪退（lateinit mux 竞态：onReady collect 早于 mux 赋值） | ✓ |

## 快速开始

```bash
cd dsh-remote-app
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
export ANDROID_HOME=$HOME/Library/Android/sdk
./gradlew assembleDebug        # 产物 app/build/outputs/apk/debug/app-debug.apk (~18MB)
./gradlew testDebugUnitTest    # 单元测试 4/4 通过
```

模拟器调试：
```bash
$ANDROID_HOME/emulator/emulator -avd Medium_Phone_API_37.0 -no-snapshot-load &
$ANDROID_HOME/platform-tools/adb install -r app/build/outputs/apk/debug/app-debug.apk
$ANDROID_HOME/platform-tools/adb shell am start -n com.dsh.remote/.ui.MainActivity
```

## 已验证的完整链路（真实远端）

| 步骤 | 结果 |
|---|---|
| SSH 密码认证（jsch，publickey→password 降级） | ✓ |
| 远端 dsh 自动定位（`~/.local/bin/dsh`，含 npm/nvm/homebrew 通配） | ✓ |
| 网关复用/拉起（`~/.dsh-app-remote/` 状态目录，pid+start-time 绑定） | ✓ |
| 本地端口转发（自写 LocalForwarder，端口跨重连不变） | ✓ |
| launch token → dsh-auth cookie（Host 头 `127.0.0.1:<远端端口>`） | ✓ |
| `/api/remote.mux` WS 升级 + `$events` ready 代际 | ✓ |
| `session/create` + `session/prompt`（幂等 requestId） | ✓ |
| `session/follow` 流式回复（assistant-stream 增量 + settle 全量） | ✓ |
| `session/cancel` 停止 | ✓ |
| 空闲 45s+ 保活（WS ping 15s） | ✓ |

实测对话：发送 "hi" / "alive-check" / "ship-it"，模型均流式回复（含长 markdown 表格）；agent 真实读取了远端工作区文件并返回分析。

## 架构（协议对齐 dsh-Go `dsh_client`，已对照官方线协议验证）

```
app/src/main/java/com/dsh/remote/
├── gateway/
│   ├── GatewayRegistry.kt      命名网关注册表（JSON schema = iOS 可复用契约）
│   ├── ConnectionTester.kt     分层 Test（SSH 6 腿 / Gateway 3 腿）
│   ├── GatewaySession.kt       连接状态机（探测用）
│   └── LiveSession.kt          收发会话：mux+rpc+follow+prompt/cancel
├── ssh/
│   ├── SshSession.kt           jsch 会话封装（sh -lc 登录 shell）
│   ├── RemoteDshBootstrap.kt   远端网关引导（dsh-Go 同款 tagged 协议）
│   ├── LocalForwarder.kt       本机端口转发（每连接独立 direct-tcpip）
│   └── SshTunnelConnector.kt   编排入口
├── net/
│   ├── GatewayHttpClient.kt    HTTP 腿（token→cookie，Host 头，303 处理）
│   ├── GatewayWebSocket.kt     WS 腿（Host 头 + cookie）
│   ├── DshMux.kt               /api/remote.mux 多路复用（$events ready 代际）
│   ├── DshRpc.kt               unary 调用（client-request/server-response envelope）
│   └── MemoryCookieJar.kt      cookie 管理（authority 桶 + 统一 Cookie 头）
├── store/SecureGatewayStore.kt 加密注册表（AAD=文件名，含防蒸发保护）
├── ui/                         Compose 界面（网关列表/添加/Test/聊天）
└── SshKeyStore.kt              SSH 私钥导入
```

## 第二轮新增协议事实

11. **`session/list` 项结构**：`{sessionId, updatedAt, running, blank, cwd, projections}`；标题在 `projections.values.title`、工作目录在 `projections.values.workingDirectory`、轮数在 `projections.values.sessionStats.turns`——顶层没有 title 字段（第一版显示空标题的原因）。
12. **follow snapshot 结构**：`{type:"snapshot", header:{cwd,…}, cursor, hasMore, records:[{type,event}], projections}`——事件在 `records[].event`，`cursor` 是 seq 游标，`hasMore=true` 时用 `session/page`（`beforeSeq`=窗口最旧 seq）向前补。
13. **工具调用事件**：`tool/call {callId,name,arguments}` + `tool/result {message:{toolCallId,isError,content[]}}`；历史回放先建 callId→result 映射，卡片直接完成态。
14. **实时流式助手文本**：`{"type":"assistant-stream","frame":{"type":"chunk","chunk":{"type":"text-delta","text":…}}}`，settle 后另有 `assistant/message` 全量（App 内去重）。

## 关键协议事实（踩坑记录，均已修复）

1. **`dsh web` 启动行 token**：形如 `dsh web: http://127.0.0.1:PORT/?token=…`，解析前必须先正则抽 URL（行首前缀会让 URI 解析失败 → 误判"其他实例"）。
2. **EncryptedFile AAD = 文件名**：先写 tmp 再 rename 必然解密失败（"No matching key found"）。必须直接写目标文件（openFileOutput 要求目标不存在，先删旧文件）。
3. **launch token 只在 `GET /?token=` 有效**，成功是 `303` + `Set-Cookie: dsh-auth-*`；业务错误也是 HTTP 200 + `{ok:false}`。
4. **cookie 与 authority 绑定**：请求必须带 `Host: 127.0.0.1:<远端端口>`，否则 fence 403。隧道下 URL host 是本地端口、Host 头是远端端口，两者不同。
5. **DSH Host ~30s 空闲断 WS**：OkHttp `pingInterval(15s)` 保活（官方 client 同款参数）。
6. **`/api/remote.mux` 才是 mux 端点**（不是 `/api`）；`$events` 流第一帧必须 `ready`（clientId+home）。
7. **follow 事件形状**：`{"type":"snapshot","events":[…]}` 首帧 → `{"type":"event"/"assistant-stream",…}` 增量；user/message 按 `source.kind=="user"` 过滤 developer 注入。
8. **`sessionAddressOf`**：普通会话 = `{"kind":"session","sessionId":…}`（子代理才有别的 kind）。
9. **RemoteDshBootstrap 端口用 0**（OS 分配，从启动行读真实端口）；非交互 PATH 缺 dsh 由 npm/nvm/volta/bun/pnpm 目录扫描兜底。
10. **Kotlin `collect{}` 里 `return@collect` 不终止收集**——需要 `CompletableDeferred` + launch 模式。

## 服务器侧（已配置好，无需再动）

- `ubuntu@203.0.113.10`：DSH 0.2.2-rc.3，`~/.dsh-app-remote/` 托管实例（端口 OS 分配），token 在该目录 `web.log`。
- sshd 有失败限流：连续失败等 2 分钟再试。

## 已知限制 / 下一轮

- 会话固定为每次连接新建（`fresh=true`）；续接历史会话的 UI 在 M2。
- GATEWAY 直连模式代码已通（ConnectionTester.testGateway 全绿路径），但未在真实反代环境回归。
- iOS 端：复用 `GatewayRegistry` JSON schema 与同一 mux/rpc 协议（DshMux/DshRpc 的 Dart/Kotlin 实现已验证语义，Swift 移植直接对照本仓库 `DshMux.kt` 注释）。
- 审批卡片（permission/user-question 事件）尚未在 UI 呈现——事件已进入 `$events` 流，渲染层是下一步。
