# OPPO 流体云（灵动岛）接入实现方案

> 面向 QuayBot（`com.dsh.remote`）的 OPPO 流体云适配。目标形态来自需求：
> - **收起态（胶囊）**：多会话运行 → 显示运行中会话个数；单会话运行 → 实时显示该会话当前动作（思考 / 调用工具 / 查看文件 / 修改文件 / 执行命令 …）。
> - **展开态（面板）**：有待审批 / 待提问 → 显示审批、提问与回复动作；无待办 → 显示**今日工作时长**（今日所有会话使用时长）与**今日消耗 token**。
>
> 本文是 `docs/COLOROS-ISLAND-INTEGRATION.md` 的 OPPO 落地细化：那份文档定下的「厂商无关状态层 + 适配层」架构继续有效，本文把胶囊/面板双视图、今日统计、OPPO 动作回调三块补齐。

---

## 0. 结论先行

1. **一条状态机，两个视图**。胶囊和面板不是两条独立通知，而是同一次 `reduce` 产出的 `IslandSnapshot.capsule` 与 `IslandSnapshot.panel`。这样点击展开时内容不会跳变、计时锚点一致。
2. **OPPO 有两条上岛路径，能力不同**：
   - **A. SeedlingSupportSDK（流体云模板）**：OPPO 官方泛在卡片路径，`SeedlingCardWidgetProvider` + `SeedlingTool.updateData()`。能填胶囊/面板多个字段、能主动 `requestShowPanel` 切面板；**需 OPPO 白名单（包名 + 签名 + 服务）**。
   - **B. Android 16 Live Updates（原生）**：ColorOS 16 完整兼容，`POST_PROMOTED_NOTIFICATIONS` + `setRequestPromotedOngoing(true)` + `setShortCriticalText()` + `ProgressStyle`。**无需白名单**，但胶囊只认 `shortCriticalText`（建议 ≤7 字），面板靠通知展开。
   - **C. 普通常驻通知兜底**：任何机型都能看到内容，但不是真「岛」。
   
   三条路径共用同一个 `IslandSnapshot`，只换渲染适配层。建议排期：**C → B → A**，A 到位前产品功能完整可用。
3. **更新频率硬上限 1 次/秒**（OPPO 文档明确「推荐最大更新频率 1 秒一次」），工具步进用 900ms 合并窗口 + 指纹去重；审批/提问穿透节流。
4. **今日统计必须本地累计**，不能只靠服务端投影：`usageFlow.totalTokens` 是单会话整段累计值，要在客户端按「日期 key + 会话增量」累加；工作时长按会话 running 区间并集计算，避免并发重复计时。
5. **岛上不放原文**：只放标签与 ≤18 字摘要，长内容（审批理由、问题全文、路径参数）点击进 App。锁屏不直接执行审批/回答。

---

## 1. OPPO 侧已核对的事实与边界

引用来源：

- [流体云模板（modular 组合模板）](https://open.oppomobile.com/documentation/page/info?id=12658)：API 3.0+ 组合模板含**胶囊态**与**展开态**，由「顶部信息 + 核心信息 + 底部信息」组成；核心信息可单独显示，顶部/底部不能单独使用；不支持开发者改动样式。
- [流体云卡片设置项](https://open.oppomobile.com/documentation/page/info?id=13330)：`SeedlingCardOptions` 支持 `requestShowPanel`（true 面板 / false 胶囊，需白名单）、`requestHideStatusBar`、`isMilestone`（里程碑影响可见性，非里程碑仍可更新数据）、`showHostMap`（面板内滑动 / 面板外点击分别配置）、`remindType`（OPPO 建议优先用它替代 requestShowPanel）、`extensibleActionMap`、`shouldShake`、`stateDuration`。
- [SeedlingSupportSDK 接入指南](https://open.oppomobile.com/documentation/page/info?id=12719)：需申请泛在卡片服务 → 开发 UPK（OML 模板）→ 接入 SDK；继承 `SeedlingCardWidgetProvider` 收生命周期回调（子线程，勿做 UI）。
- [SeedlingTool](https://open.oppomobile.com/documentation/page/info?id=12696)：`updateData(card, businessData, cardOptions)` / `updateAllCardData` / `isSupportFluidCloud(context)`；更新频率 ≤ 1 秒一次。
- [服务接入指南](https://open.oppomobile.com/documentation/page/info?id=13572)：接入前需确认服务形态、QPS、包名、AppID、卡片模板、**是否支持多实例**；云侧/端侧方案选型。
- [ColorOS 16 原生 Live Updates 实战复盘](https://blog.yehenest.com/posts/miao-time-dynamic-island-fluid-cloud)：准入五件套 `POST_PROMOTED_NOTIFICATIONS` + `contentTitle` + `ongoing` + `setRequestPromotedOngoing(true)` + 富样式（`ProgressStyle`）；**胶囊只认 `shortCriticalText`**，不设时系统回退 `contentTitle` 硬截断；前台服务是后台刷新可靠性的分水岭。
- [ColorOS 16 采用开放生态设计](https://www.ithome.com/0/890/345.htm)：遵循 Google 实时活动 API 即可打通流体云。

边界写死：

- 胶囊文本极短（≤7 字为佳，超长会被硬截断）。
- 面板字段由 OPPO 模板决定，自定义 `RemoteViews` **不上岛**，只用于 C 档通知栏展开视图。
- 白名单/字段未到位前，A 档用**逻辑槽位**（`capsule.main` / `capsule.sub` / `panel.title` / `panel.lines` / `panel.actions`）描述，映射表留在 `OppoFluidCloudAdapter`，不污染上层。
- 用户在系统里关掉「实况通知」即无岛 → C 档必须常驻可用。

---

## 2. 总体架构（沿用既有分层，补 OPPO 适配）

```
LiveSession / GatewayViewModel / DailyUsageTracker          ← 现有数据源 + 新增统计
   │  flows: sessions / approvals / cards / activity / usage / daily
   ▼
IslandSource          汇总成 IslandInput（纯数据，无 Android 依赖）
   ▼
IslandArbiter         纯函数：IslandInput → IslandSnapshot{ capsule, panel }
   ▼
IslandPublisher       节流 / 指纹去重 / 抢占 / 冷却 / 前台抑制 / 展开态切换
   ▼
IslandRenderer        把 snapshot 渲染成各档载荷
   ├─ OppoFluidCloudAdapter    A 档：SeedlingTool.updateData + SeedlingCardOptions
   ├─ Android16LiveAdapter     B 档：PromotedOngoing + shortCriticalText + ProgressStyle
   └─ NotificationFallback     C 档：NotificationCompat 常驻（RemoteViews 展开）
   ▼
系统胶囊 / 面板 / 通知中心 / 锁屏
   ▲
IslandActionReceiver  批准 / 拒绝 / 回答 / 打开 / 停止 → 回调 LiveSession
```

原则不变：`IslandArbiter` 无副作用、可单测、可回放；发布器只做时间策略；渲染器只做字符串与字段映射。

新增包：`app/src/main/java/com/dsh/remote/island/`。

---

## 3. 数据契约：一个快照，两个视图

### 3.1 模型

```kotlin
package com.dsh.remote.island

/** 收起态（胶囊）内容。 */
sealed interface CapsuleView {
    /** ≥2 个会话在运行 */
    data class RunningCount(val count: Int, val sinceMs: Long) : CapsuleView
    /** 恰好 1 个会话在运行 */
    data class SingleActivity(
        val sid: String,
        val kind: ActivityKind,
        val label: String,      // "读取文件" / "修改文件" / "思考中" …
        val detail: String,     // ≤18 字，文件名 / 命令首行 / 关键词
        val sinceMs: Long,
    ) : CapsuleView
    /** 无运行会话：胶囊收起（岛由待办或统计维持时可给一行概览） */
    data object Idle : CapsuleView
}

/** 展开态（面板）内容。 */
sealed interface PanelView {
    /** 有待办：审批 / 提问 / 计划审查，附可执行动作 */
    data class Pending(
        val items: List<PendingItem>,   // 最多 3 行，超出折叠为"还有 N 项"
        val totalPending: Int,
        val othersRunning: Int,
    ) : PanelView

    /** 无待办：今日工作概览 */
    data class DailyStats(
        val dateLabel: String,          // "今日 12-04"
        val workTimeText: String,       // "3 小时 12 分"
        val tokensText: String,         // "128.4k tokens"
        val sessionsToday: Int,
    ) : PanelView
}

data class PendingItem(
    val sid: String,
    val kind: Kind,                     // APPROVAL / QUESTION / PLAN_REVIEW / ACTION_CARD
    val title: String,                  // "需要审批" / "需要你回答"
    val body: String,                   // ≤ 一行：工具名 + reason / 问题 header
    val actions: List<IslandAction>,    // 最多 3 个
)

data class IslandAction(
    val op: String,                     // approve / deny / answer / open / stop
    val label: String,                  // "批准" / "拒绝" / "选项A" / "查看"
    val eventId: String = "",
    val callId: String = "",
    val optionIndex: Int = -1,
)

data class IslandSnapshot(
    val capsule: CapsuleView,
    val panel: PanelView,
    val updatedAt: Long,
    val fingerprint: String,            // 两视图文本 + 图标 + 计时锚点哈希
    val capabilities: IslandCapabilities,
)

data class IslandCapabilities(
    val oppoSdkAvailable: Boolean = false,   // A 档
    val promotedOngoing: Boolean = false,    // B 档
    val usePanelApi: Boolean = false,        // requestShowPanel / remindType 是否生效
    val supportsChronometer: Boolean = true,
)
```

### 3.2 为什么双视图是一次 reduce

- 胶囊宽度 ~96dp，只能放 `RunningCount` 或 `SingleActivity`；面板才有空间放审批/提问/今日统计。
- 两者来自同一 `IslandInput`，展开瞬间内容不会重新计算，避免「胶囊显示 2 项运行、展开却显示今日统计」的错位。
- `panel` 在有待办时优先 `Pending`，无待办时**恒定回落** `DailyStats`——这正是需求里「没有这些操作的时候显示今日工作时长和 token」。

---

## 4. 数据源接入与缺口

### 4.1 已有（无需改协议）

| 数据 | 现有来源 | 位置 |
|---|---|---|
| 各会话 running / 状态 / 等待标签 | `sessionsFlow: List<SessionSummary>`（`running` / `statusKind` / `waitingLabel`） | `gateway/LiveSession.kt:1431-1496` |
| 当前会话 running + turn 起点 | `runningFlow` / `turnStartTimeFlow` | `LiveSession.kt:874-879` |
| 工具分类与文案 | `DshChatModel.ActivityKind` + `classifyActivity()` + `runningLabel()` / `doneLabel()` | `ui/screens/chat/DshChatModel.kt`（ActivityKind 16 类） |
| 待审批 | `approvalsFlow: List<PendingApproval{eventId,agentId,toolName,callId,reason}>` | `LiveSession.kt:881-890` |
| 待提问 / 行动卡 / 计划审查 | `cardsFlow: List<DshCards.Card>`（含 `questions[].options[]`、`settled`） | `LiveSession.kt:772-774`、`gateway/DshCards.kt:48-77` |
| 文件改动摘要 | `changesSummaryFlow` | `LiveSession.kt:865-866` |
| 审批/回答提交 | `respondApproval(eventId, allow)` / `answerQuestion(callId, items)` | `LiveSession.kt:1178 / 1208` |
| 单会话 token 累计 | `usageFlow: SessionUsageStats.totalTokens` | `LiveSession.kt:174-200` |
| 运行中数量（退后台已在用） | `sessionsFlow.count { it.running }` | `ui/GatewayViewModel.kt:1009` |
| 前台服务宿主 | `DshKeepAliveService` | `notify/DshKeepAliveService.kt` |

### 4.2 需要新增（3 处，均为小改）

**1. `activityFlow`：当前会话最新一步动作**（胶囊单会话视图靠它）

```kotlin
data class ActivityTrace(
    val sid: String,
    val kind: DshChatModel.ActivityKind,
    val label: String,          // runningLabel(kind, preparing=false)
    val detail: String,         // basename / 命令首行 / 关键词，≤18 字
    val updatedAt: Long,
)
private val _activityFlow = MutableStateFlow<ActivityTrace?>(null)
val activityFlow: StateFlow<ActivityTrace?> = _activityFlow
```

更新时机（全部复用已有事件点，不新增订阅）：

| 事件 | 位置 | 动作 |
|---|---|---|
| `tool/call` | transcript 事件处理 | `kind=classifyActivity(name)`，`detail=summarize(args)` |
| `turn/start` | 已有 | 写入 `startedAt`，`runningSinceBySession[sid]=now` |
| running 翻转 | `previousRunningSessionIds` 维护处（`LiveSession.kt:1447` 周边） | 进入写 `runningSince`，离开移除并结算今日时长 |
| 完成/报错 | `lastTurnOutcomeNotifiedAt` 处 | 交给发布器发收尾卡 |

`detail` 摘要规则：`read/grep` → basename / 关键词；`edit/write` → `文件名 +N −M`；`bash` → 命令行首行；`web_*` → 域名；其余 → 工具名。统一走 `IslandText.fit(s, 18)`。

**2. `runningSinceBySession`**：每个会话的开始运行时刻，多会话计时锚点。

**3. `DailyUsageTracker`：今日工作时长 + 今日 token**（新文件 `island/DailyUsageTracker.kt`）

```kotlin
object DailyUsageTracker {
    data class Daily(
        val dateKey: String,        // "2026-12-04"，设备本地日期
        val activeMs: Long,         // running 区间并集时长
        val tokens: Long,           // 今日累计 token 增量
        val sessionIds: Set<String>,
    )

    fun onRunningChanged(sid: String, running: Boolean, now: Long)
    fun onTokensUpdated(sid: String, totalTokens: Long, now: Long)
    fun snapshot(now: Long): Daily
    fun resetIfNewDay(now: Long)    // 跨天归零并持久化
}
```

实现要点：

- **时长 = 今日所有会话 running 区间的并集**（墙钟），并发运行不重复计时；如需「按会话求和」可加开关，默认并集更贴近「今天工作了多久」。
  - 维护 `openSince: Map<sid, Long>`；`false→true` 记起点，`true→false` 把 `[start, now]` 压入今日区间表；`snapshot()` 合并区间求长度。区间表按小时压缩（相邻/重叠合并），上限 512 段。
- **token = 各会话 `totalTokens` 的正向增量之和**。`lastTotalBySession` 记录上次值，`max(0, new - last)` 计入今日 bucket；会话重连/重置时若 `new < last` 视为新会话，不倒扣。
- **持久化**：DataStore（或 SharedPreferences）存 `{dateKey, activeMs, tokens, sessionIds, lastTotalBySession}`，每次变化节流 5s 落盘一次，进程重启后读回；日期变化即清零 token 与区间表。
- **时区**：用设备本地时区；`dateKey` 作为唯一键，跨天自动切。
- **可选增强**：若 DSH 投影给出 `modelMs + toolMs`（`SessionUsageStats` 已有），优先用它作为更精确的「AI 工作时长」来源，running 区间并集作为兜底。

---

## 5. 仲裁规则（IslandArbiter.reduce）

```kotlin
fun reduce(input: IslandInput, now: Long): IslandSnapshot
```

`IslandInput` 含：`approvals`、`cards`、`sessions`、`runningSince`、`activity`、`daily`、`activeSid`、`appForeground`、`dismissedAt`、`now`、`prefs`。

判定顺序（短路）：

1. **总开关关闭 / 无通知权限 / 渠道被关** → 两视图均 `Idle`（保活通知不受影响）。
2. **面板先定内容**：
   - `approvals` 非空 → `Pending(APPROVAL)`，取最早一条，动作 `[批准, 拒绝, 查看]`。
   - 否则 `cards` 中未 `settled` 且 `kind ∈ {QUESTION, PLAN_REVIEW, ACTION_CARD}` → `Pending(QUESTION/...)`：
     - 单选且选项 ≤3 → 每个选项一个 `answer` 动作 + `查看`；
     - 多选或 >3 → 只留 `回答` + `查看`。
   - 否则 → `DailyStats(daily)`。
3. **胶囊再定内容**：
   - `running >= 2` → `RunningCount(count, sinceMs = min(runningSince))`。
   - `running == 1`：
     - 若该会话有 `activity`（且未过期）→ `SingleActivity(kind, label, detail, sinceMs)`；
     - 否则退化 `SingleActivity(kind=THINKING, label="模型响应中", detail="", sinceMs=turnStart)`。
   - `running == 0` → `Idle`（岛由待办或今日统计维持；无待办且无运行时可按开关决定是否常驻今日概览）。
4. **抑制**：`appForeground && activeSid == 目标 sid` 时，轨迹类不上岛（审批/提问不受抑制）。
5. **划掉冷却**：`dismissedAt` 后 5 分钟内只允许审批/提问/错误上岛，轨迹与计数静默。

**锚点连续**：`single ↔ multi` 切换共用 `ISLAND_NOTIFICATION_ID = 20001`，锚点从「本轮开始」平滑换成「最早任务开始」，计时不清零。

---

## 6. 胶囊态文案映射（关键需求）

| 场景 | 胶囊主文本（`shortCriticalText` / `capsule.main`） | 副文本（`capsule.sub`，A 档有则填） |
|---|---|---|
| 2 会话运行 | `2 项运行` | `最长 12:04` |
| 3 会话运行 | `3 项运行` | `最长 12:04` |
| 单会话 · 思考 | `思考中` | `正在梳理审批链路`（开关控制） |
| 单会话 · 读文件 | `查看文件` | `LiveSession.kt` |
| 单会话 · 改文件 | `修改文件` | `LiveSession.kt +42 −7` |
| 单会话 · 搜代码 | `搜索代码` | `approval 命中 8 处` |
| 单会话 · 执行命令 | `运行命令` | `./gradlew assembleDebug` |
| 单会话 · 看图片 | `查看截图` | `0003.png` |
| 单会话 · 子智能体 | `协调子智能体` | `reviewer` |
| 单会话 · 待提问 | `等你回答` | 问题首行（≤18 字） |

- 统一 `IslandText.fit(text, maxChars)`：全角按 2、半角按 1，末尾 `…`，不换行不缩进，避免岛宽呼吸。
- B 档胶囊**必须用 `setShortCriticalText()`**，否则回退 `contentTitle` 硬截断。
- 小图标统一 `R.drawable.ic_stat_dsh` 单色版（彩色会被裁成白块）。

---

## 7. 展开态映射与动作（关键需求）

### 7.1 面板内容

**有待办时：**

```
顶部：workstation · 重构审批链路
核心：需要审批：bash
     （另有 2 个任务运行中）
动作：[批准] [拒绝] [查看]
```

```
核心：需要你回答：部署到哪个环境？
选项：[测试] [预发] [查看]
```

- 多条待办显示「还有 N 项待处理」，动作作用于最早一条，`查看` 进 App 处理全部。
- 正文只放一行摘要，完整 reason / 问题全文进 App。

**无待办时（今日概览）：**

```
顶部：今日概览 · 12-04
核心：工作 3 小时 12 分
副行：消耗 128.4k tokens
底部：今日活跃 5 个会话 · 更新于 19:04
```

### 7.2 OPPO A 档字段映射（逻辑槽位 → 模板）

`businessData: JSONObject` 按已批准的模板填字段；模板未到位时按下表定义逻辑槽位，映射表集中在 `OppoFluidCloudAdapter`：

| 逻辑槽位 | 胶囊态 | 展开态 |
|---|---|---|
| `capsule.main` | `RunningCount.count` / `SingleActivity.label` | — |
| `capsule.sub` | `since` 时长 / `detail` | — |
| `panel.title` | — | `Pending.title` / `今日概览` |
| `panel.line1` | — | `Pending.body` / `工作时长` |
| `panel.line2` | — | `另有 N 项 / 消耗 tokens` |
| `panel.actions` | — | `IslandAction[]`（→ `extensibleActionMap` / 点击 intent） |

触发展开：`SeedlingCardOptions.requestShowPanel = true`（需白名单）或 `remindType`（OPPO 建议优先）；面板内上滑收起为胶囊走 `showHostMap`。状态变化发 `isMilestone = true`，进度类发 `false`（仍更新数据但不动可见性）。

### 7.3 动作回调与安全

```kotlin
object IslandActionReceiver : BroadcastReceiver()   // exported=false
```

| op | 参数 | 落到 |
|---|---|---|
| `approve` / `deny` | `eventId` | `LiveSession.respondApproval(eventId, allow)` |
| `answer` | `callId` + `optionIndex` | `LiveSession.answerQuestion(callId, listOf(AnswerItem(id, listOf(label))))` |
| `open` | `sid` | `MainActivity` + `EXTRA_SESSION_ID`（复用现有深链） |
| `stop` | `sid` | 仅当当前活跃会话时 `live.cancel()`，否则 `open` |

硬约束：

1. **锁屏不直接执行**：receiver 先查 `KeyguardManager.isDeviceLocked()`，为真则拉起 App 并提示解锁，绝不锁屏放行工具调用。
2. `PendingIntent` 一律 `FLAG_IMMUTABLE`，`requestCode = (op+sid+callId).hashCode()`，避免互相覆盖。
3. 岛上面不显示完整路径/命令行参数；通知 `setVisibility(PRIVATE)` + `setPublicVersion` 只留动作。
4. `stop` 只对当前活跃会话生效。

---

## 8. 发布策略（IslandPublisher）

| 触发 | 策略 |
|---|---|
| 审批 / 提问出现或被处理 | 立刻 flush（穿透节流），A 档可主动 `requestShowPanel=true` |
| turn 开始 / 结束 / 报错 | 立刻 flush |
| 工具步进（call/result） | 900ms 合并窗口，只取最后一条；单会话胶囊据此更新 |
| 多会话计数变化 | 900ms 合并 |
| token 流 / 思考增量 | 忽略，只在 idle→thinking 翻转时更新 |
| 今日统计刷新 | 30s 一次（时长文本分钟级即可）；跨分钟由前台服务触发 |
| 计时 | 不每秒 notify；A/C 档文本相对时长 30s 刷，B 档交给系统 chronometer |
| 指纹相同 | 跳过 notify |

渠道：新增 `CHANNEL_ISLAND = "dsh_island"`，`IMPORTANCE_DEFAULT`（静默渠道在部分 ROM 不会被提升为实况），渠道内 `setSound(null)`。岛通知 id `20001` 与保活通知 id `10001` 分开；若实测互相顶掉，用 `islandOnServiceNotification` 开关二选一。

---

## 9. 文件与改动清单

**新增 `app/src/main/java/com/dsh/remote/island/`：**

| 文件 | 职责 |
|---|---|
| `IslandState.kt` | `CapsuleView` / `PanelView` / `IslandSnapshot` / `PendingItem` / `IslandAction` / `IslandCapabilities` / `IslandPrefs` |
| `IslandArbiter.kt` | 纯函数仲裁（§5），带 `now`，可回放单测 |
| `IslandText.kt` | `ActivityKind`→标签、摘要、`fit()`、fingerprint |
| `IslandSource.kt` | flows 合成 `IslandInput`；`ActivityTrace` 类型 |
| `DailyUsageTracker.kt` | 今日时长 + token 累计与持久化（§4.2） |
| `IslandPublisher.kt` | 节流 / 去重 / 抢占 / 冷却 / 展开切换 |
| `IslandRenderer.kt` | 通用字符串与图标构造 |
| `OppoFluidCloudAdapter.kt` | A 档：`SeedlingCardWidgetProvider` + `SeedlingTool.updateData` + `SeedlingCardOptions` 映射 |
| `Android16LiveAdapter.kt` | B 档：`PromotedOngoing` + `shortCriticalText` + `ProgressStyle`（反射/兼容库，编译期不锁 36） |
| `NotificationFallback.kt` | C 档：`NotificationCompat` + `RemoteViews` 展开视图 |
| `IslandActionReceiver.kt` | 动作回调 + 锁屏闸（§7.3） |
| `res/layout/island_small.xml` / `island_expanded.xml` | C 档展开：3 行轨迹 + 2 按钮 |

**改动：**

| 文件 | 改动 |
|---|---|
| `gateway/LiveSession.kt` | 加 `activityFlow` / `ActivityTrace` / `runningSinceBySession`；在既有事件点更新 |
| `ui/GatewayViewModel.kt` | 建 `IslandSource`+`Publisher`，随 `activeLive` 生命周期启停；`onAppBackgrounded/Foreground` 对齐（现 `GatewayViewModel.kt:1005`） |
| `notify/DshNotificationManager.kt` | `CHANNEL_ISLAND` / `ISLAND_NOTIFICATION_ID` / 岛偏好读写 / `buildIslandNotification()` |
| `notify/DshKeepAliveService.kt` | 岛宿主 + 跨分钟主动刷新；`startForeground` 路径零挂起 |
| `ui/screens/chat/SettingsScreen.kt` | 通知页新增「流体云」组：总开关、是否显示思考摘要、前台是否显示、今日统计开关 |
| `AndroidManifest.xml` | `IslandActionReceiver`（`exported=false`）+ `POST_PROMOTED_NOTIFICATIONS` |
| `app/build.gradle.kts` | A 档加 OPPO SDK 依赖 + 仓库；B 档 `androidx.core:core-ktx` 升到支持 `NotificationCompat` 新 API 的版本 |

---

## 10. 分阶段落地（可独立验收）

| 阶段 | 内容 | 验收 |
|---|---|---|
| S0 | `activityFlow` + `runningSinceBySession` + `DailyUsageTracker` | 单测：工具序列 → `ActivityTrace`；跨天归零；并发 running 并集时长 |
| S1 | `IslandArbiter` + 双视图快照（无通知） | 单测：§11 矩阵全绿 |
| S2 | C 档通知 + `IslandPublisher` 节流（真机通知栏） | 计时连续、900ms 合并、无闪断 |
| S3 | B 档 ColorOS 16 原生 Live Updates | `dumpsys notification` 出现 `PROMOTED_ONGOING`，胶囊显示 `shortCriticalText` |
| S4 | 动作回调 + 锁屏闸 | 点批准聊天页状态同步；锁屏不解锁不放行 |
| S5 | A 档 OPPO SDK（白名单到位后） | 胶囊/面板字段正确，`requestShowPanel` 能切面板 |
| S6 | 设置项 + 灰度 | 关闭开关完全回落现有通知行为 |

S0–S4 不依赖 OPPO 审批，可先上；S5 是增益。

---

## 11. 测试矩阵

| # | 输入 | 期望胶囊 | 期望面板 |
|---|---|---|---|
| 1 | 1 会话 running + 工具 edit | `修改文件` | 无待办 → `今日工作 X / tokens Y` |
| 2 | 1 会话 running + 思考 | `思考中` | 同上 |
| 3 | 2 会话 running | `2 项运行` | 无待办 → 今日概览 |
| 4 | 3 会话 running + 1 待审批 | `3 项运行` | `需要审批：{tool}` + `[批准][拒绝][查看]` |
| 5 | 单会话 + 提问 2 选项 | `等你回答` | `[选项A][选项B][查看]` |
| 6 | 提问多选 5 选项 | `等你回答` | 只留 `[回答][查看]` |
| 7 | 待办被处理 | 回到轨迹/计数 | 回落到今日概览（计时不清零） |
| 8 | 跨天（本地 00:00） | — | 今日时长/token 归零重新累计 |
| 9 | 两会话并发运行 1 小时 | `2 项运行` | 今日工作时长 = 1 小时（非 2 小时） |
| 10 | 前台同会话看轨迹 | 不上岛 | — |
| 11 | 划掉岛后 1 分钟 | 轨迹/计数静默 | 仅审批可再上岛 |
| 12 | 锁屏点「批准」 | — | 不执行，拉起 App 待解锁 |
| 13 | 无通知权限 / ColorOS 关闭实况 | — | C 档照常；岛消失不可感知 |
| 14 | 1 秒内 20 条 tool 事件 | 最多 2 次 notify | — |
| 15 | OPPO SDK 不可用 | B/C 档接管 | 内容不变 |

真机验收（ColorOS 16 一台 + 非 ColorOS 一台）：胶囊文本不换行不跳宽；前台服务被杀后岛同步撤销；审批动作在面板与通知栏都可点；熄屏 30 分钟后今日统计仍准确。

---

## 12. 风险与对策

| 风险 | 对策 |
|---|---|
| OPPO 白名单未批 / 模板字段太少 | A 档做增益，C/B 档功能完整；逻辑槽位与映射表隔离，字段到位只改 adapter |
| 更新被 ROM 丢弃 | 900ms 合并 + 指纹去重 + 计时交给系统；审批穿透 |
| 胶囊与保活通知互顶 | `islandOnServiceNotification` 开关，实测二选一 |
| 今日统计跨进程丢失 | DataStore 每 5s 节流落盘 + 启动读回 + 跨天归零 |
| 并发会话时长重复计 | running 区间并集算法（默认），可切求和 |
| 敏感信息泄露到锁屏 | 岛只显示 basename/截断首行；`setVisibility(PRIVATE)` + 公共版本 |
| FGS 启动超时崩应用 | `startForeground` 同步、零挂起、带 `runCatching`，失败 `stopSelf()` |
| 后台分钟刷新被分桶推迟 | 依赖已有前台服务保持活跃；不用 `setAlarmClock`（触发厂商告警 + 权限崩溃） |

---

## 13. 本方案做出的默认决定（无需逐条确认，可按需改）

- 岛存在条件：**有运行会话或有待办**；无待办且无运行时默认隐藏（今日统计只在岛已存在、展开时填充）。
- 今日工作时长 = 今日 running 区间**并集**（墙钟），不是按会话求和；可加开关切换。
- 多会话胶囊只给「个数 + 最长时长」，不逐任务轮播（刻意信息节流）。
- 待办最多显示 3 行，动作最多 3 个；超出进 App。
- 思考摘要默认关闭（`island_show_thinking=false`），避免敏感内容上岛。
- 前台同会话默认不上岛，审批/提问除外。
- 优先级：**C 兜底 → B 原生 → A SDK**，A 档白名单到位前不进入主验收路径。

---

## 附：退出 App 后岛必须常驻的实现要点（已落地）

首个实现里岛通知是用普通 `NotificationManager.notify()` 发布、生命周期绑在 ViewModel 的 `viewModelScope`
上，用户退出 App / 进程被回收时 `onCleared()` 触发 `clearAll()` 主动撤销岛，导致「退出 App 岛消失」。
修正为以下机制：

1. **前台服务宿主**：新增 `IslandHostService`（`START_STICKY`，`startForeground(id=20001)`）。
   进程被杀后系统自动重建服务，`onStartCommand(null)` 从持久化 spec 重建岛通知。
2. **通知快照持久化**：`IslandNotification.save()` 每次 render 把通知所需纯文本（标题/文本/多行/胶囊 chip/
   计时锚点/动作）写入 SharedPreferences；服务重启用 `load()` 恢复。
3. **退出只 detach 不 clear**：`GatewayViewModel.onCleared()` 调用 `publisher.detach()`（停收集器、
   保留岛通知）；只有显式「断开连接 / 关闭开关 / 岛被划掉冷却」才 `stop() → clearAll()` 撤销。
4. **双保险**：岛通知同时以普通 `notify()` 发布（同 id），普通通知在进程死亡后由系统保留；
   前台服务保证长期保活与 ColorOS 提升为实况。
5. **划掉最近任务**：`onTaskRemoved()` 不主动停服务；`START_STICKY` + 持久化 spec + 普通通知三重兜底。

验证方式：连接后让会话运行 → 上岛 → 上划退出 App（或 `adb shell am force-stop com.dsh.remote`）→
状态栏胶囊应继续显示；重新打开 App 恢复会话后岛内容无缝接续。

### 根因二：上岛字段从未写入（core 版本 bug，已修复）

即便通知常驻，"退后台不上岛"的真正拦路 bug 是**上岛字段根本没写进通知**：

1. 项目依赖 `androidx.core:core-ktx:1.13.1`，它**没有** `setRequestPromotedOngoing()` /
   `setShortCriticalText()` 方法（core 1.17.0+ 才有）。原实现用反射调用这两个方法，
   在 1.13.1 上 `getMethod()` 永远抛 `NoSuchMethodException` → 反射静默失败 →
   通知从未请求 promoted、也没有胶囊文本 → 系统永远不会把它当实时活动提升到流体云。
   - 证据：`javap androidx.core.app.NotificationCompat$Builder`（core 1.13.1）无这两个方法；
     core 1.17.0 才有，且其 AAR 元数据要求 `minCompileSdk=36` / AGP≥8.9.1（当前是 compileSdk 34 / AGP 8.5.2，不能简单升级）。
2. `ProgressStyle` 找错包：它是平台类 `android.app.Notification.ProgressStyle`（API 36），
   不在 `androidx.core` 里，原来的 `Class.forName("androidx.core.app.NotificationCompat$ProgressStyle")` 必失败。
3. 前台服务与 `notify()` 用同一 id 20001 发布了两条通知，后者覆盖前者且不带 promoted extras，
   最终留在通知栏的是普通通知。

修复（不改 compileSdk / AGP / core 版本）：

- 新增 `LiveUpdates.apply(builder, chip, requestPromotion)`，用 `NotificationCompat.Builder.addExtras()`
  直接写系统认识的 key：`android.requestPromotedOngoing`(boolean) 与 `android.shortCriticalText`(String)。
  这正是官方 `EXTRA_REQUEST_PROMOTED_ONGOING` 的底层值，任何 core 版本都能编译、低版本系统安全忽略。
- 富样式用 `BigTextStyle`（官方文档明确合格），不再依赖找错包的 ProgressStyle。
- 只有前台服务作为 id 20001 的唯一发布源，移除 `notify()` 同 id 覆盖。
- 不再用 `SDK_INT < 36` 或权限查询做"提前放弃"：始终写入 extras，由系统/ROM 自行决定是否提升。
- 单测 `LiveUpdatesExtraTest` 固化两个 key 值与"core 1.13.1 无官方方法"这一前提。

**仍需真机确认的外因**：ColorOS 14/15 的流体云走 OPPO 私有 Seedling SDK（A 档，需白名单 + card_id），
原生 Live Updates 提升仅 ColorOS 16 / Android 16 支持。若设备是 ColorOS 14/15，即便通知字段正确，
也只能进通知栏、无法上岛——这属于平台能力边界，需 OPPO 白名单才能覆盖。
`adb shell dumpsys notification | grep -i promot` 可确认系统是否收到提升请求（`PROMOTED_ONGOING` flag）。

### 根因三：空闲退后台不上岛（已修复）

现象：只有审批/提问时才上岛，空闲退后台不上岛。原因：仲裁器把"无运行会话 + 无待办"判成
`CapsuleView.Idle`（文案"QuayBot/DSH 远程连接"），渲染层直接 `clearAll()` 撤岛。修复：

1. 新增 `CapsuleView.DailyOverview(workTimeText, tokensText)` 胶囊形态：空闲也能显示有实质内容的今日概览。
2. 仲裁规则：空闲态且 `alwaysOn && !appForeground && panel is DailyStats` → `DailyOverview`；
   前台空闲仍 `Idle`（用户在看 App 时不打扰）。
3. 新增偏好 `island_always_on`（默认 true，「退出 App 后常驻上岛」开关）；`approvalOnly` 与它互斥、优先。
4. 渲染层 idle 判定改为只看 `capsule is Idle`，`DailyOverview` 算有效上岛状态，不再撤销。
5. 退后台链路：`onAppBackgrounded → publisher.setForeground(false) → publishInternal(force)`
   会在空闲时产出 DailyOverview 并发布；`onCleared → detach()` 只停收集不撤岛，前台服务常驻。
6. 文案：胶囊 chip「今日概览」、标题「今日工作 X」、副文本「消耗 Y tokens」；三档适配层全部补齐新分支。
7. 单测新增 5 条（#15–#19）覆盖：退后台空闲上 overview、关常驻则 idle、前台空闲 idle、
   approvalOnly 优先、关今日概览则 idle。

### 优化：展开显示任务计划 + 静止态显示设备名/在线状态（已落地）

按用户反馈做了两点体验优化：

1. **任务计划进度**：会话有 `todos` 投影时，展开态显示 `PanelView.Plan`——
   标题「任务计划 (5/6)」，步骤逐行列出，✓ 已完成 / ▶ 当前步骤 / ○ 待办，
   与官方对话页顶部的任务计划一致。数据源 `LiveSession.todosFlow`，由 `GatewayViewModel`
   订阅后经 `IslandPublisher.scheduleMerge()` 刷新。优先级：审批 > 提问 > 计划 > 今日概览/设备。
2. **静止态改为设备信息**：原来静止态（无会话运行、无待办、无计划）展开显示工作时长/token，
   现改为 `PanelView.Device`——当前连接设备名 + 在线/离线；胶囊 `CapsuleView.DeviceStatus`
   显示设备名（离线时加「离线·」前缀），替代原今日概览胶囊。工作时长/token 在运行态面板
   （`DailyStats`）仍保留。设备名取 `GatewayEntry.name`，在线状态由连接/断连生命周期维护
   （`bindIsland` 设在线；`setDevice(name, online)` 更新）。
3. 三档适配层（Live Updates chip / OPPO 模板字段 / 通知展开文本）全部补齐 Plan/Device 新分支；
   单测新增 #20–#23 覆盖计划进度、全完成、审批优先、运行中胶囊保持动作+面板显示计划。

注：`island_show_daily_stats` 开关仍控制运行态面板是否显示今日统计；静止态现在恒显示设备信息。

### 优化：计划态胶囊显示完成进度 + 灵动岛图标随工具实时切换（已落地）

按用户反馈再优化两点：

1. **有任务计划时胶囊不再显示运行状态**：会话存在 `todos` 计划时，胶囊改为
   `CapsuleView.PlanProgress(done, total)`——标题「任务计划 5/6」、副文本「已完成 5 项 · 共 6 项」，
   优先级高于运行计数/单任务动作。展开态仍是 `PanelView.Plan` 逐步骤清单。
   计划完成进度变化（任一 todo 状态翻转）经 `todosFlow → scheduleMerge()` 实时刷新。
2. **左侧小图标随实时工具调用变化**：不再固定 `ic_stat_dsh`。新增 12 个单色通知图标
   （thinking / file / search / edit / terminal / code / web / subagent / plan / question / tool / plan_progress），
   `IslandIcons.iconName(kind)` 把 `ActivityKind` 映射到图标资源名。
   - `IslandSnapshot.activityKind` 记录当前最新工具活动（`LiveSession.activityFlow`）；
   - `IslandNotificationSpec.iconName` 随 spec 持久化，进程重启重建岛时图标不丢；
   - 前台服务/兜底/Live Updates 三条通知构建路径统一用 `IslandIcons.resolve()` 解析资源 id；
   - 图标名纳入 `fingerprint`，所以"工具变了但文案没变"也会触发刷新；
   - 计划态也跟随实时工具：turn/end 清空 activity 后回落为计划清单图标。
   单测 `IslandIconsTest` 6 条覆盖图标多样性与计划态优先级。

### 根因四：release 包灵动岛不显示（资源压缩删图标，已修复）

现象：0.1.40 升级后 release/上架包灵动岛完全不显示，debug 包正常。
排查证据（systematic-debugging Phase 1）：

- `aapt2 dump resources <release.apk>`：13 个 `ic_stat_*` 只剩资源 ID 行，没有 `type=XML` 文件行；
  `unzip -l <release.apk> | grep ic_stat` 返回 0 个文件，而 debug APK 里 13 个 XML 全在。
- 0.1.40 把 `setSmallIcon(R.drawable.ic_stat_dsh)` 改成 `IslandIcons.resolve()` 的
  `context.resources.getIdentifier()` 动态查找。图标从此没有静态 `R.drawable.*` 引用，
  release 的 `isShrinkResources=true` 判定它们「未使用」全部删除。`getIdentifier()` 仍能拿到
  ID（ID 表保留以稳定索引），但对应文件已是空壳 → `setSmallIcon` 发出无效通知 →
  ColorOS 拒绝提升/显示 → 灵动岛消失。

修复：新增 `res/raw/keep.xml`，用 `tools:keep` 显式列出全部 13 个 `ic_stat_*` drawable。
验证：`aapt2 dump resources` 现在每个图标都有 `type=XML` 文件行（混淆成 `res/zO.xml` 等属正常），
13/13 全部保住；`getIdentifier()` 路径无需改动。

**通用规则**：凡是只通过 `getIdentifier()` / 反射 / 字符串名引用的资源，在开启
`isShrinkResources` 的 release 构建里必须写进 `keep.xml`，否则一定被删。

---

## 参考

- [流体云模板](https://open.oppomobile.com/documentation/page/info?id=12658)
- [流体云卡片设置项](https://open.oppomobile.com/documentation/page/info?id=13330)
- [SeedlingSupportSDK 接入指南](https://open.oppomobile.com/documentation/page/info?id=12719)
- [SeedlingTool](https://open.oppomobile.com/documentation/page/info?id=12696)
- [服务接入指南](https://open.oppomobile.com/documentation/page/info?id=13572)
- [ColorOS 16 原生 Live Updates 实战复盘](https://blog.yehenest.com/posts/miao-time-dynamic-island-fluid-cloud)
- 仓库内既有设计：[docs/COLOROS-ISLAND-INTEGRATION.md](./COLOROS-ISLAND-INTEGRATION.md)
