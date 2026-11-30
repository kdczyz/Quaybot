# 会话切换 / 排队发送「卡住 + 死会话」修复（0.1.10）

> 症状：新发会话或插话排队偶尔把一次发送卡在半路；会话列表最下方多出一个**从不执行的死会话**，
> 聊天页底部同时挂着「⚠ 发送失败：会话已切换，消息未发送（可重新输入）」和一条
> 「XX · 8秒 · 中断」的运行条，位置一直被占着，而真正在跑的回合都在它上面。

## 一、现场证据（Host 侧 session 日志，2026-11-30）

| 会话 | createdAt | 内容 | 结论 |
|---|---|---|---|
| `session-512a3a1a…` | 14:59 | turn 8 起于 16:00:07，user/message **含 2 张图**，16:04:06 被用户中止 | 这条消息 **真的发出去了**，而手机上报了「发送失败」 |
| `session-126ca9b7…` | 16:08:08 | 只有 session 头 + permission/sandbox/approval，**0 条消息、0 个 turn** | 死会话（孤儿空白会话） |
| `session-435f58c7…` | 16:08:21 | 16:09:33 收到真正的用户请求 | 真正干活的那张 |

13 秒内 Host 上多出两张会话，其中一张是空的 —— 这就是「占着位置不执行」的那个。

## 二、根因

### 根因 1：`session/create` 没有任何单飞 —— 连点/超时重试就多留一张空会话

`LiveSession.openSession(null)` 对并发完全开放：连接页自动开新会话、手动「新建会话」、
RPC 超时重试、`withTimeoutOrNull(45s)` 取消后重试，都会各自打一发 `session/create`。
`openGeneration` 只能作废**后到者**的 UI 写入，**已经在 Host 上建出来的会话收不回来**：
它既没有被任何 `sessionId` 引用，也没有消息，就永久躺在列表里。

### 根因 2：发送失败提示按「文本 + 图片数」配对，会和已经落地的真实行打架

`prompt()` 在挂起（`awaitReady(12s)`、`ensureConnected`）期间如果会话被切走，会抛
`会话已切换，消息未发送`。上层的 `notifySendFailed` 只按文本/图片数找乐观项，
而那条消息**上一发已经被 Host 收下**（follow 已回灌真实 user 行）——
于是聊天流里同时存在「真实气泡」和「⚠ 发送失败红条」，自相矛盾；用户据此重发，服务端真的收到两条。

### 根因 3：切会话只清了 transcript，没清「运行痕迹」

`_jobsFlow` / `_runningCommandsFlow` 是 LiveSession 级的，不随 `transcript.reset()` 清空，
也不随 `sessionId` 变化重启订阅。上一会话那条「XX · 8秒 · 中断」就原地留在输入框上方：
位置一直占着、点了中断也不结束 —— 就是那条「死了但不消失」的运行条目。

### 根因 4：排队占位没有兜底回收

`pendingQueueSubmissions` 只在「投影里出现」或「已不在运行」时被清。
投影刷新失败 / 会话中途切换时，这条占位会永久挂在输入框上方的 Dock 上，
用户再发消息就叠在它后面排队。

## 三、修复

| # | 位置 | 改动 |
|---|---|---|
| 1 | `LiveSession.openSession` | 新建会话走 `blankSessionMutex` 单飞：等锁期间复用同一个空白会话，不再 mint 第二个 |
| 2 | `LiveSession.createSession` | **先落号再发 RPC**（`session-<uuid>` 通过 `request.sessionId` 传给 Host）。Host 的 claim 语义：这个 id 仍空白就复用，已有 turn 才另建 —— 超时/取消/重试天然幂等 |
| 3 | `LiveSession.prompt` | 第一条消息成功投递后消费掉这个号，下次「新建会话」才会真开新的一张 |
| 4 | `LiveSession.prompt` | 所有投递失败统一抛 `SendAttemptFailed(requestId)`，失败提示带 requestId 精确配对 |
| 5 | `LiveSession.confirmOptimistic` | 同 requestId 的真实行回灌时，连带撤下「失败红条」——消息已经发出去了，不能再报失败 |
| 6 | `LiveSession.clearRunnerState` | 切会话 / 新建会话时停掉 `job/list` 订阅并清空 `_jobsFlow`、`_runningCommandsFlow` |
| 7 | `LiveSession.sweepStaleQueueSubmission` | 30 秒后复核：真实行已落地，或「已停 + 投影刷新成功 + inbox 没有」→ 撤掉 Dock 占位 |

### 判定规则（纯函数，可单测）

```kotlin
shouldClearFailedNotice(failedRequestId, deliveredRpcId)   // 同 requestId 才算“已经发出去”
shouldSweepQueueEntry(confirmed, running, projectionsFresh, inInbox)
```

宁可多显示一条正在排队的，也不抹掉用户真在排队的消息 —— 所以 `running == true`、
投影没刷成功、inbox 里还有它，这三种情况一律保留。

## 四、验证

```sh
./gradlew :app:testDebugUnitTest   # 295 个用例全绿（新增 SendFailureNoticeTest 6 例）
./gradlew :app:assembleDebug       # dist/QuayBot-0.1.10-debug.apk
```

`classes3.dex` 里可验证新符号：`pendingBlankSessionId` / `sweepStaleQueueSubmission` /
`shouldClearFailedNotice`。

## 五、残留

已存在的死会话（如 `session-126ca9b7…`）不会被自动删除：
在 Host 上的目录为 `~/.dsh/sessions/--home-ubuntu-Desktop-public-bot--/session-126ca9b7…`，
确认无人引用后可直接删除该目录（或在桌面端归档）。App 侧只对**未选中的**空白会话隐藏
（`visibleSummaries.filter { !it.blank || it.sessionId == sessionId }`），
所以「当前正坐在一张空会话里」时它仍会显示 —— 这是有意保留的空会话页。
---

# 追加修复：「排队消息未被执行」但消息其实已经执行（2026-11-30 16:29:23 现场）

> 症状：聊天流里气泡、跨步注入、`正在分析请求 · 3步` 全都在动，底部却弹
> 「排队消息未被执行，原文已放回输入框」，输入框里又出现一份同样的文字 ——
> 用户一不留神就会再发一次。

## 时间线（Host 侧日志，`session-2a5d8e69…`）

| 时刻 | 事件 |
|---|---|
| 16:29:23.648 | `agent/inbox/spliced` → next-turn 插入这条 prompt |
| 16:29:23.650 | `turn/start` turn 1 |
| 16:29:23.651 | `agent/inbox/spliced` → 同一个 next-turn 被移除（**claim**） |
| 16:29:23.738 | `user/message` 落日志（`source.rpcId = req-3-…`） |

**3 毫秒**内完成「进队列 → 被 claim」。手机端在 inbox 投影里“见过又消失”，
于是走孤儿复核 `promptStillPending`，但那一刻（投递后 6 秒的首轮检查）
若 `rpcId` 没认出来或事件尚未回灌，就落到“inbox 没有 + 没确认”= 判定为孤儿。

## 根因

`promptStillPending` 只看「rpcId 是否已在 transcript」「inbox 里还有没有」，
**没有把“会话正在跑”当成证据**，也没有内容兜底：

- claim 与 `user/message` 回灌之间存在毫秒级时序差，且两条通道（投影 / 事件）不同步；
- rpcId 一旦没对上（老网关、snapshot 重放、字段差异），真实行存在也认不出来；
- 于是“已经执行”的消息被判成“未被执行”，原文被塞回输入框。

## 修复（`LiveSession`）

孤儿判定收敛成**四个条件同时成立**的纯函数：

```kotlin
shouldDeclareOrphan(delivered, running, inInbox, projectionsFresh)
    = !delivered && !running && !inInbox && projectionsFresh
```

- `delivered`：rpcId 精确命中 **或** 内容兜底命中
  （`isContentDelivered`：流里有非乐观的同文本/同图片数/同文件数、且时间不早于本次发送的真实 user 行）；
- `running`：`_runningFlow || transcript.running` —— 有回合在动就一律按“仍在排队”，绝不误杀；
- `inInbox`：投影里还有它 → 正常排队；
- `projectionsFresh`：投影没刷成功 → 证明不了服务端没有它。

`markOrphaned` 再加一道双保险：内容已经在流里时只清理乐观项，**不回填输入框、不弹提示**。

真实孤儿（服务端确实没有这条）仍会被清理：等回合结束后投影变化会再次触发复核，
那时 `running=false`，才允许判定。

## 验证

```sh
./gradlew :app:testDebugUnitTest   # 311 个用例全绿（新增 OrphanDecisionTest 5 例）
./gradlew :app:assembleDebug       # dist/QuayBot-0.1.10-debug.apk
```

APK dex 内可查：`shouldDeclareOrphan` / `isContentDelivered` / `agentIsRunning` /
`pendingBlankSessionId` / `SendAttemptFailed`。
