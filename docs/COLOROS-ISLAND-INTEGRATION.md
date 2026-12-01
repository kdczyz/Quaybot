# ColorOS 灵动岛（实况通知）对接方案

面向 QuayBot（`com.dsh.remote`）的 ColorOS 岛对接设计：把远端 DSH 的 Agent 运行轨迹、任务计数、
审批与提问收成**一条岛状态**，经可替换的渲染层投到 ColorOS 14+ 的灵动岛／流体云（实况通知）。

本文先钉住**厂商无关的契约**（状态模型、仲裁、节流、动作回调），厂商字段全部收在适配层里；
拿到 OPPO 接入文档后只填 `ColorOsIslandAdapter` 的映射表，不动上层。

---

## 1. 结论先行

1. **能不能上岛**：ColorOS 的实况通知是**申请制**——第三方要主动上岛必须走 OPPO 开放平台接入
   （包名＋签名指纹白名单＋模板字段），未接入时只能寄望系统把某条常驻通知"提升"，不可控。
   因此本方案把能力拆成三档，任缺一档都不影响其余两档工作：

   | 档 | 形态 | 依赖 | 本方案态度 |
   |---|---|---|---|
   | T1 | 普通通知（常驻 + 计时 + 展开轨迹 + 动作按钮） | 无 | **必做，一期交付** |
   | T2 | ColorOS 实况通知／流体云（真上岛，系统模板） | OPPO 开放平台白名单 + 模板字段 | 契约先建好，映射后填 |
   | T3 | Android 16 `Notification.ProgressStyle` + promoted ongoing | `compileSdk 36` + `POST_PROMOTED_NOTIFICATIONS` | 编译层层兜底，二期随 SDK 升级 |

2. **单/多任务的呈现分歧不靠"开两条通知"解决**：岛是**单例**（固定通知 id），内部用仲裁器
   在「待审批 > 单任务轨迹 > 多任务聚合 > 空闲」之间原地切换内容。多条通知会互相顶掉，
   在 ColorOS 上表现为岛闪烁、计时归零。

3. **计时不要自己刷新**：单任务与多任务都用 `setWhen(startAt, true)` + `setUsesChronometer(true)`
   交给系统画秒表，否则每秒 `notify()` 必然被 rate-limit 丢弃，用户看到"卡住的秒表"。

4. **轨迹只给标签＋一句摘要**，不给整段思考：岛宽有限（标题 ≈ 14 全角字），且思考原文属敏感内容，
   默认只显示"思考中"与开关控制的首 18 字摘要。

---

## 2. 本项目已有的接口面（不改协议就能取到的数据）

| 数据 | 现有来源 | 位置 |
|---|---|---|
| 会话 running / 状态灯 / 等待标签 | `LiveSession.sessionsFlow`（`SessionSummary.running` / `statusKind` / `waitingLabel`） | `gateway/LiveSession.kt:1413` |
| 当前会话 running + 本轮开始时间 | `runningFlow` / `turnStartTimeFlow` | `LiveSession.kt:858` |
| 工具轨迹（思考/读/搜/改/命令/子智能体…） | `DshChatModel.ActivityKind` + `classifyActivity(name)` + 轨迹记录 | `ui/screens/chat/DshChatModel.kt:195,238` |
| 工具名 → 中文动作标签 | `runningLabel()` / `doneLabel()` | `DshChatModel.kt:254,291` |
| 待审批（`$events` waterfall） | `approvalsFlow`（`PendingApproval{eventId,agentId,toolName,callId,reason}`） | `LiveSession.kt:863` |
| 提问 / 行动卡 / 计划审查 | `cardsFlow`（`DshCards.Card{callId,kind,title,body,questions,settled}`） | `LiveSession.kt:883` + `DshCards.kt:61` |
| 文件改动摘要（+N −M） | `changesSummaryFlow` / `deliverablesFlow` | `LiveSession.kt:844` |
| 审批/提问的提交入口 | `respondApproval(eventId, allow)` / `answerQuestion(callId, items)` | `LiveSession.kt:1160,1190` |
| 停止运行 | `cancel()` → `session/cancel` | `LiveSession.kt:5532` |
| 前台服务宿主 | `DshKeepAliveService`（`FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING`） | `notify/DshKeepAliveService.kt` |
| 通知中心/渠道/偏好 | `DshNotificationManager`（6 个渠道、去重、同会话抑制） | `notify/DshNotificationManager.kt` |
| 现有"运行中数量"推算 | `sessionsFlow.count { it.running }`（已在退后台时用到） | `ui/GatewayViewModel.kt:1007` |

缺口只有两处，都属小改：

1. **每个会话的"开始运行时刻"**：`previousRunningSessionIds` 已在 running 翻转处维护（`LiveSession.kt:1498,1615`），
   在旁边记一个 `runningSinceBySession[sid] = now` 即可，多任务聚合的计时就有权威锚点。
2. **当前会话的"最新一步动作"**：轨迹记录目前只喂右侧栏时间线（`RightSidebar.kt:477`）。
   新增 `activityFlow: StateFlow<ActivityTrace?>`，在 transcript/tool 事件处更新（见 §6）。

---

## 3. ColorOS 侧的事实与边界

- ColorOS 14 起提供「实况通知」，展示区在前摄挖孔两侧的胶囊位置；ColorOS 15/16 延续该能力，
  部分版本内称「流体云」。用户在 `设置 › 通知与状态栏 › 实况通知` 可整体关闭——**关闭即无岛**，
  所以任何"上岛"逻辑都必须有一路"通知栏"降级，不能把体验押在岛上。
- 系统自带的通话/录音/计时/导航/打车/外卖属于系统模板；**第三方应用**要上岛需在 OPPO 开放平台
  申请实况通知接入，拿到模板与字段规范后按模板上报。模板决定了「你能填几个字段」：
  一般是图标、主文本、副文本、计时或进度、以及有限的动作入口，**不支持任意 RemoteViews 上岛**。
- 因此产品边界写死：
  - 岛上只出现**短文本**（见 §7 文案规范），长内容一律"点击进 App"；
  - 展开大卡（系统允许时）才放 3 行轨迹与 2 个按钮；
  - 自定义 `RemoteViews` 只用于 T1 通知栏展开视图，**不假设**它能上岛。
- 机型/版本差异（是否显示副文本、是否接受 chronometer、是否允许长驻）以灰度实测为准，
  适配层用 `IslandCapabilities` 描述探测结果，不把差异散落到业务代码。

---

## 4. 总体架构

```
LiveSession / GatewayViewModel / DshNotificationManager        ← 现有数据源（不动协议）
        │  flows: sessions / approvals / cards / activity / turnStart
        ▼
 IslandSource            汇总成 IslandInput（纯数据，无 Android 依赖）
        ▼
 IslandArbiter           纯函数：IslandInput + now → IslandSnapshot（优先级 + 内容）
        ▼
 IslandPublisher         节流 / 去重 / 抢占 / 收尾卡 / 冷却 / 前台抑制
        ▼
 IslandRenderer          NotificationCompat 构造（T1）
   ├─ ColorOsIslandAdapter   T2 模板字段映射（白名单到位后启用）
   ├─ Android16Promoter      T3 ProgressStyle（compileSdk 36 后启用）
   └─ FallbackNotification   普通通知（任何一档失败都走这里）
        ▼
 系统岛 / 通知栏 / 锁屏
        ▲
 IslandActionReceiver     批准 / 拒绝 / 选项 / 查看 / 停止 → 回调 LiveSession
```

设计原则：**仲裁器无副作用**（可单测、可回放），**发布器只做时间策略**，**渲染器只做字符串与图标**。
这样 ColorOS 改模板时只碰渲染层最后一段。

新包：`app/src/main/java/com/dsh/remote/island/`。

---

## 5. 状态模型（IslandSnapshot）

```kotlin
package com.dsh.remote.island

/** 岛的四种业务形态；优先级即枚举顺序。 */
sealed interface IslandContent {
    /** P0：待审批（工具越权 / 行动确认 / 计划审查）。 */
    data class Approval(
        val sid: String, val sessionTitle: String,
        val eventId: String, val callId: String,
        val toolName: String, val reason: String,
        val othersRunning: Int,
    ) : IslandContent

    /** P0：待回答（ask_user_question / propose_action）。 */
    data class Question(
        val sid: String, val sessionTitle: String,
        val callId: String, val header: String,
        val body: String, val options: List<String>,   // 最多 3 个可直选
        val othersRunning: Int,
    ) : IslandContent

    /** P1：单任务轨迹脉冲。 */
    data class SingleTask(
        val sid: String, val sessionTitle: String,
        val startedAtMs: Long,
        val activity: ActivityKind,       // 复用 DshChatModel.ActivityKind
        val detail: String,               // 文件名 / 命令 / 关键词，≤18 字
        val trail: List<String>,          // 最近 3 步， newest last
    ) : IslandContent

    /** P2：多任务聚合。 */
    data class MultiTask(
        val running: Int, val waiting: Int,
        val earliestStartMs: Long, val oldestTitle: String,
    ) : IslandContent

    /** P2：结束态（完成/中断/报错），停留 3s 后自动撤销。 */
    data class Outcome(
        val sid: String, val kind: String,   // completed / interrupted / error
        val title: String, val remainingRunning: Int,
    ) : IslandContent

    data object Idle : IslandContent
}

data class IslandSnapshot(
    val content: IslandContent,
    val updatedAt: Long,
    /** 内容指纹：文本+图标+计时锚点的哈希，相同则不重复 notify。 */
    val fingerprint: String,
    val capabilities: IslandCapabilities,
)

data class IslandCapabilities(
    val hasVendorTemplate: Boolean = false,  // T2
    val hasPromotedOngoing: Boolean = false, // T3
    val supportsChronometer: Boolean = true,
    val supportsBigText: Boolean = true,
)
```

`ActivityKind` 已存在于 `DshChatModel`；动作到文案的映射直接复用其 `runningLabel/doneLabel`，
避免岛与聊天页说两套话。

---

## 6. 数据源接入（interface / 改动点）

```kotlin
/** 当前会话的最新一步动作：岛的单任务形态靠它。 */
data class ActivityTrace(
    val sid: String,
    val startedAtMs: Long,              // 本轮 turn 起点（turnStartTimeFlow）
    val kind: DshChatModel.ActivityKind,
    val toolName: String,
    val detail: String,                 // basename / 命令首行 / 命中数；已截断
    val trail: List<String>,            // 最近 3 步 doneLabel 串
    val updatedAt: Long,
)
```

新增（`LiveSession`）：

```kotlin
private val _activityFlow = MutableStateFlow<ActivityTrace?>(null)
val activityFlow: StateFlow<ActivityTrace?> = _activityFlow

private val runningSinceBySession = ConcurrentHashMap<String, Long>()
```

更新时机（全部是已有事件点，不新增订阅）：

| 事件 | 位置 | 动作 |
|---|---|---|
| `tool/call` | transcript 事件处理 | `_activityFlow = trace(kind=classifyActivity(name), detail=summarize(args))` |
| `tool/result` | 同上 | 把该步压进 `trail`（`doneLabel`），保留 3 条 |
| `turn/start` | 已有 | `startedAtMs = e.time`；`runningSinceBySession[sid] = now` |
| running 翻转 | `LiveSession.kt:1498 / 1615` | 进入时写入 `runningSinceBySession[sid]`，离开时移除 |
| 完成/报错 | `lastTurnOutcomeNotifiedAt` 处 | 交给发布器发 `Outcome` 卡 |

`detail` 取摘要而非全参数：
`read/grep` → 路径 basename 或关键词；`edit/write` → `文件名 +N −M`（有 `changesSummaryFlow` 时优先用它）；
`bash` → 命令行首行截 18 字；`web_*` → 域名或关键词；其余 → 工具名。

---

## 7. 仲裁规则（IslandArbiter）

```kotlin
data class IslandInput(
    val approvals: List<LiveSession.PendingApproval>,
    val cards: List<DshCards.Card>,           // 仅未 settled
    val sessions: List<LiveSession.SessionSummary>,
    val runningSince: Map<String, Long>,
    val activeSid: String,
    val activity: ActivityTrace?,             // 仅当 activeSid 的会话在跑
    val appForeground: Boolean,
    val dismissedAt: Long,                    // deleteIntent 时间戳
    val now: Long,
    val prefs: IslandPrefs,
)

fun reduce(input: IslandInput, now: Long): IslandSnapshot
```

判定顺序（短路）：

1. **偏好关闭 / 无通知权限 / 渠道被关** → `Idle`（不撤 keep-alive 通知）。
2. **审批**：取 `approvals.first()`（按 eventId 时间序）→ `Approval`，`othersRunning = 另一个运行会话数`。
3. **提问**：`cards.filter { !settled && kind ∈ {QUESTION, ACTION_CARD, PLAN_REVIEW} }.first()` → `Question`，
   `options` 取前 3 个 label（>3 或 `multi_select` 只给「回答」）。
4. **收尾卡**：`Outcome` 若 `now - updatedAt < 3000` 且期间无更高优先级 → 保持，之后落回 5/6。
5. **单任务**：`sessions.count { running } == 1` 且该会话有 `activity` → `SingleTask`；
   若在跑但拿不到 activity（用户不在该会话）→ 退化成 `SingleTask(activity=TOOLS, detail="等待模型响应")`，
   `trail` 为空，仍保留权威计时。
6. **多任务**：`running >= 2` → `MultiTask(running, waiting, min(runningSince), 最早那件的标题)`。
7. 否则 `Idle`。

两类抑制（在 reduce 之后、发布前）：

- **前台同会话抑制**：`appForeground && activeSid == 目标 sid` → 不上岛（用户正看着，岛是噪音）。
  审批/提问不受抑制（它们本身就是待办）。可在设置里关。
- **用户划掉冷却**：`setDeleteIntent` 收到划掉 → `dismissedAt = now`；冷却 5 分钟内只允许
  `Approval`/`Question`/`Outcome(error)` 上岛，轨迹与计数不再打扰。

**切换不重建**：所有形态共用 `ISLAND_NOTIFICATION_ID = 20001`，只改内容；
`single ↔ multi` 切换时保留 `setWhen(锚点, true)`，锚点从"本轮开始"换成"最早任务开始"，
计时不清零（用户感知是"一直在跑"）。

---

## 8. 发布与节流（IslandPublisher）

| 触发 | 策略 |
|---|---|
| 审批 / 提问出现 | 立刻 flush（穿透节流） |
| 审批被处理、提问被回答 | 立刻 flush（回到轨迹/聚合态） |
| turn 开始 / 结束 / 报错 | 立刻 flush |
| 工具步进（call/result） | 合并窗口 **900ms**，窗口内只取最后一条 |
| 模型 token 流 / 思考增量 | **忽略**，只在 idle→thinking 翻转时更新 |
| 多任务计数变化 | 合并窗口 900ms |
| 计时 | **不触发更新**（chronometer 由系统走字） |
| 内容指纹相同 | 跳过 notify |

实现要点：

```kotlin
// 单任务：真秒表
builder.setWhen(snap.content.startedAtMs, true).setUsesChronometer(true).setShowWhen(true)

// 多任务：文本式相对时长，每 30s 刷一次（避免锚点抖动导致秒表跳变）
// 标题 "② 个任务运行中"，副文本 "最长 12:04 · 会话「重构审批链路」"
```

- `setOnlyAlertOnce(true)` + `setSilent(true)`：轨迹刷新不响铃、不亮屏。
- 渠道：新增 `CHANNEL_ISLAND = "dsh_island"`，`IMPORTANCE_DEFAULT`（必须在"通知可显示"级别，
  静默渠道在部分 ROM 上不会被提升为实况），渠道内 `setSound(null)`。
- 前台服务通知（id 10001）与岛通知（id 20001）**分开**：前者是保活静默，后者承载岛。
  若实测同一 app 两条通知会导致岛被顶掉，则改为复用 10001（适配层开关 `islandOnServiceNotification`）。

---

## 9. 文案与图标规范

单任务（岛宽度极限，标题 ≤ 14 全角字，副文本 ≤ 18）：

| 工具 | ActivityKind | 主文本 | 副文本样例 |
|---|---|---|---|
| （模型流式中） | THINKING | 思考中 | 正在梳理审批链路 |
| `read` | READ | 检查文件 | LiveSession.kt · 2140 行 |
| `read_image` | READ_IMAGE | 查看截图 | frames/0003.png |
| `grep` / `glob` | SEARCH | 搜索代码 | "approval" 命中 8 处 |
| `edit` / `apply_patch` | EDIT | 修改文件 | LiveSession.kt +42 −7 |
| `write` | WRITE | 写入文件 | docs/PLAN.md |
| `bash` / `exec_command` | COMMANDS | 执行命令 | ./gradlew :app:assembleDebug |
| `run_code` | CODE | 运行代码 | python3 calc.py |
| `web_search` / `web_fetch` | WEB_* | 检索资料 | 关键词 / 域名 |
| `subagent*` | SUBAGENTS | 协调子智能体 | subagent: reviewer |
| `todo_write` / goal 族 | PLAN | 更新计划 | 7/7 |
| `ask_user_question` | QUESTIONS | 等你回答 | 问题首行 |
| 其它 | TOOLS | 调用工具 | 工具名 |

- 图标复用 `AgentTrajectoryIcons` 的 glyph 语义，状态栏小图标统一用 `R.drawable.ic_stat_dsh` 单色版
  （ColorOS 岛只认单色小图标，彩色会被裁成白块）。
- 统一截断函数 `IslandText.fit(text, maxChars)`：全角按 2、半角按 1 计宽，末尾 `…`；
  **不换行、不缩进**，避免岛宽度呼吸。

审批 / 提问卡：

```
主文本：需要审批：bash 预算 900ms
副文本：另有 2 个任务运行中
动作：[批准] [拒绝] [查看]        // 岛展开 / 通知栏都放，最多 3 个
```

提问卡在选项 ≤3 且单选时，把选项直接做成动作（`[选项A] [选项B] [查看]`），
>3 或多选只留「回答」跳转——避免在岛上做半成品交互。

---

## 10. 动作回调与安全

```kotlin
object IslandActionReceiver : BroadcastReceiver()   // exported=false，仅本应用 PendingIntent 触发
```

| op | 参数 | 落到 |
|---|---|---|
| `approve` / `deny` | `eventId` | `LiveSession.respondApproval(eventId, allow)` |
| `answer` | `callId` + `optionIndex` | `LiveSession.answerQuestion(callId, listOf(AnswerItem(id, listOf(label))))` |
| `open` | `sid` | `MainActivity` + `EXTRA_SESSION_ID`（复用现有深链常量） |
| `stop` | `sid` | 仅当 `sid == live.sessionId` 时 `live.cancel()`；否则 `open` |

安全约束：

1. **锁屏不直接执行**：receiver 里先查 `KeyguardManager.isDeviceLocked`，为真则改为拉起 App
   （携带待处理项）并提示解锁，绝不在锁屏状态仅凭一次点击放行工具调用。
2. `PendingIntent` 一律 `FLAG_IMMUTABLE`，requestCode 用 `(op+sid+callId).hashCode()` 区分，
   否则不同审批会共用同一个 intent 而互相覆盖。
3. 岛上不显示完整路径/命令行参数（只显示 basename 与截断首行），详情一律进 App。
4. `stop` 只对当前活跃会话生效（`cancel()` 走的是会话级 `session/cancel`）。

---

## 11. 跨端可选：服务端岛状态流

一期不需要。若后续要 iOS / Web / 桌面同步一个"岛"（或想在手机端省流量、少算轨迹），
在 `dsh-quay-bot` 插件侧加一个聚合端点，与本地方案**共用同一份 JSON**：

```
GET /botmode/api/island.state            → 200 { ...IslandStateDoc }
POST /botmode/api/island.action          → { op, sid, eventId?, callId?, optionIndex? }
（可选推送）mux 事件 `island/state`，seq 单调，客户端按 seq 丢弃旧帧
```

```json
{
  "schema": "quaybot.island/v1",
  "seq": 128,
  "ts": 1764586000000,
  "mode": "single",
  "host": "workstation",
  "running": 2,
  "waiting": { "kind": "approval", "count": 1 },
  "single": {
    "sid": "s_01H...", "title": "重构审批链路", "startedAt": 1764585912000,
    "activity": "edit", "label": "修改文件",
    "detail": "LiveSession.kt +42 −7",
    "trail": ["检查文件 models/user.kt", "搜索代码 approval", "修改文件 LiveSession.kt"]
  },
  "multi": { "count": 2, "since": 1764585912000, "oldestTitle": "重构审批链路", "waiting": 1 },
  "actions": [
    { "id": "approve", "label": "批准" },
    { "id": "deny", "label": "拒绝" },
    { "id": "open", "label": "查看" }
  ]
}
```

服务端聚合的收益：running 集合与 `since` 由 Host 权威给出（客户端只有"看见过"的会话）；
成本：多一条链路与时序一致性（客户端本地事件更新更快）。因此**默认本地聚合，服务端流按开关启用**，
两者同 schema，切换不改渲染层。

---

## 12. 文件与改动清单

新增 `app/src/main/java/com/dsh/remote/island/`：

| 文件 | 职责 |
|---|---|
| `IslandState.kt` | `IslandContent` / `IslandSnapshot` / `IslandCapabilities` / `IslandPrefs` |
| `IslandArbiter.kt` | 纯函数仲裁（§7），带 `now` 参数，可回放单测 |
| `IslandText.kt` | 工具→标签、`fit()` 截断、trail 组装、fingerprint 计算 |
| `IslandSource.kt` | 把 flows 合成 `IslandInput`；`ActivityTrace` 类型 |
| `IslandPublisher.kt` | 节流/去重/抢救性 flush/收尾卡/冷却 |
| `IslandRenderer.kt` | `NotificationCompat` 构造、动作、`setWhen`+chronometer、deleteIntent |
| `ColorOsIslandAdapter.kt` | T2 模板映射（字段表留空待文档；`enabled=false` 默认） |
| `Android16Promoter.kt` | T3 `ProgressStyle` + `FLAG_PROMOTED_ONGOING`（反射，编译期不依赖 36） |
| `IslandActionReceiver.kt` | 动作回调 + 锁屏闸（§10） |
| `res/layout/island_small.xml` / `island_expanded.xml` | T1 展开视图：3 行轨迹 + 2 按钮 |

改动：

| 文件 | 改动 |
|---|---|
| `gateway/LiveSession.kt` | 加 `activityFlow` / `ActivityTrace` / `runningSinceBySession`；在既有事件点更新 |
| `ui/GatewayViewModel.kt` | 建 `IslandSource`+`Publisher`，随 `activeLive` 生命周期启停；`onAppBackgrounded/Foreground` 对齐 |
| `notify/DshNotificationManager.kt` | `CHANNEL_ISLAND`；`ISLAND_NOTIFICATION_ID`；岛相关偏好的读写；`buildIslandNotification()` 委托渲染器 |
| `notify/DshKeepAliveService.kt` | 作为岛宿主（进程常驻担保），服务通知与岛通知的 id 策略开关 |
| `ui/screens/chat/SettingsScreen.kt` | 通知页新增「灵动岛」组（总开关、轨迹/审批可见范围、前台是否显示、思考摘要开关） |
| `AndroidManifest.xml` | `IslandActionReceiver`（`exported=false`）；`POST_PROMOTED_NOTIFICATIONS`（T3 用） |

---

## 13. 分阶段落地

| 阶段 | 内容 | 可独立验收 |
|---|---|---|
| S0 | `activityFlow` + `runningSinceBySession`（纯数据，不动 UI） | 单测：工具调用序列回放产生正确 `ActivityTrace` |
| S1 | 仲裁器 + 快照（无通知） | 单测：8 组场景矩阵（见 §14） |
| S2 | T1 渲染 + 发布器节流（真机通知栏看到计时与 3 行轨迹） | 真机：秒表连续、900ms 合并、无闪断 |
| S3 | 审批/提问抢占 + 动作 + 锁屏闸 | 真机：点批准后聊天页状态同步、锁屏不解锁不放行 |
| S4 | 多任务聚合 + 完成卡 + 划掉冷却 | 真机：2 会话并发时计数/最长时长正确 |
| S5 | T2 OPPO 模板映射（白名单到位） | 真机：岛胶囊显示模板字段；关掉厂商开关回落 T1 |
| S6 | T3 `compileSdk 36` 分支 | 模拟器 API 36：promoted ongoing 生效 |

S0–S4 不依赖任何 OPPO 审批，可先上；S5/S6 是增益。

---

## 14. 测试矩阵（仲裁器单测 + 真机）

| # | 输入 | 期望 |
|---|---|---|
| 1 | 1 会话 running，有 activity | `SingleTask`，标题=动作标签，chronometer 锚点=turn 起点 |
| 2 | 2 会话 running | `MultiTask(2, 0, 最早 start)`，标题含计数 |
| 3 | 3 会话 running，其中 1 个待审批 | `Approval`，副文本 "另有 2 个任务运行中" |
| 4 | 审批被批准（settled） | 1s 内回落 `MultiTask`/`SingleTask`，计时不清零 |
| 5 | 提问含 2 选项 | `Question`，动作=选项A/选项B/查看 |
| 6 | 提问多选 5 选项 | 动作只留「回答」 |
| 7 | 应用在前台且正看该会话 | 不上岛（审批/提问除外） |
| 8 | 用户划掉岛后 1 分钟 | 轨迹/计数静默；仅审批可再上岛 |
| 9 | 无 POST_NOTIFICATIONS 权限 | `Idle`，不抛异常 |
| 10 | ColorOS 关闭实况通知 | T1 通知照常（岛消失不可感知） |
| 11 | 同一秒内 20 条 tool 事件 | 最多 2 次 notify（1s 窗口 + 指纹去重） |
| 12 | 完成任务 | `Outcome` 停留 3s 后撤销；仍有其他任务时落回 `MultiTask` |
| 13 | 运行会话从列表消失（Host 重启） | 5s 内清掉该会话的 `runningSince`，计数不虚高 |
| 14 | 锁屏点「批准」 | 不执行审批，拉起 App 待解锁 |

真机验收（ColorOS 15 一台 + 非 ColorOS 一台）：

- 岛/通知标题不跳宽（连续 200 次轨迹更新无换行）；
- 秒表与真实运行时长误差 < 1s，熄屏 30 分钟后仍准确；
- 审批动作在岛展开态与通知栏展开态都可点；
- 前台服务被杀后（手动停止）岛同步撤销。

---

## 15. 风险与对策

| 风险 | 对策 |
|---|---|
| OPPO 不给白名单 | T1 全功能可用；岛形态作为 S5 增益，不写进主路径验收 |
| 模板字段太少（只允许标题+计时） | 轨迹降级为"标题轮播"（每 2.5s 换一条，宽度用 `fit()` 固定），副文本放弃 |
| 频繁 update 被 ROM 丢弃 | 900ms 合并 + 指纹去重 + 计时交给系统；审批穿透 |
| 岛与前台服务通知互相顶掉 | `islandOnServiceNotification` 开关，实测后二选一 |
| 敏感信息泄露到锁屏 | 岛永不显示全路径/参数；通知 `setVisibility(PRIVATE)` + `setPublicVersion` 只留动作 |
| 多会话事件缺失（未 follow 的会话） | 只给"运行中·已用时"基础态，不假装知道动作；服务端流可补 |
| ColorOS 关闭实况/勿扰 | 检测 `NotificationManager.areNotificationsEnabled()` + 渠道 importance，设置页直接给跳转 |

---

## 16. 设置项（默认值）

| key | 默认 | 说明 |
|---|---|---|
| `island_enabled` | true | 岛总开关（关=完全回到现有通知行为） |
| `island_scope` | `all` | `all` 全轨迹 / `approval_only` 只上审批与提问 |
| `island_in_foreground` | false | 前台同会话是否仍上岛 |
| `island_show_thinking` | false | 是否显示思考摘要前 18 字 |
| `island_multi_detail` | `count_time` | 多任务只给数量+时间（按需求固定为默认，不提供别的形态） |
| `island_on_service_notification` | false | 岛复用前台服务通知（ROM 兼容开关） |
| `island_vendor_template` | true | 厂商模板（白名单到位才生效） |

多任务形态按需求**不提供"逐任务轮播"选项**：只要 running ≥ 2，岛就只显示数量与运行时间，
点开进 App 看详情——这是刻意的信息节流，避免岛在多任务时变成旋转木马。

---

## 附：与现有通知系统的关系

现有 6 类事件通知（完成/中断/报错/审批/提问/网关）**保留不动**——它们是"事件记录"，可回看；
岛是"当前状态"，是常驻单例。二者共用 `DshNotificationManager` 的渠道与权限检测，但：
岛不参与 `recentDelivered` 去重表（它的去重靠 fingerprint），也不进 `activeNotifIdsBySession`
（否则切会话时会被顺手清掉）。审批通知可以同时存在（岛 + 通知栏各一条），
在设置里可以单独关掉"审批也发通知栏"，只留岛。