# 对话工作步骤的显示与收起

设置位置：`设置 → 工作步骤与展示`。四个 Host 字段各管一件事：

- `transcriptView`：显示多少步骤、思考和工具详情；
- `collapseTiming`：完成的工具流程何时收起；
- `foldedReplies`：已收起轮次保留全部 Assistant 回复还是最终回答；
- `performanceUsage`：右侧轨迹统计详细程度，在独立「性能与用量」页修改。

## 显示档位

| 档位 | 运行中 | 历史流程 | 思考与工具详情 |
| --- | --- | --- | --- |
| 简洁 `compact` | 最新 1 条步骤 | 按时机收成摘要 | 点开流程和单条工具查看 |
| 标准 `standard` | 最新 3 条步骤与实时摘要 | 按时机收成摘要 | 点开流程和单条工具查看 |
| 详细 `detailed` | 全部步骤，超长运行组先铺尾部 12 步 | 可按时机收成摘要，点击展开全部 | 思考与工具详情默认隐藏 |
| 完全展开 `verbose` | 全部步骤 | 始终展开 | 思考全文与工具详情默认展开 |

折叠窗口始终取最新尾部。展开时更早步骤补在上方，最新一行位置不跳。

## 收起状态机

- 最新轮回答仍在生成：流程保持展开，所有回复正常显示。
- `completion`：整轮结束后，未手动展开的流程收成一行摘要。
- `next-input`：最新轮保持展开并保留全部回复；下一次新消息、通知、重试或压缩记录推进轮次后，旧轮才收起。
- `foldedReplies=final`：只在流程已收起时保留该轮最终回答；`all` 则保留全部回复。
- 用户手动展开已收起流程：该轮中间 Assistant 回复一并恢复；再次收起后重新应用回复保留偏好。
- 一轮有多个过程组时，只要仍有一个组手动展开，该轮回复就保持完整。

所有行类型（User、Assistant、ProcessGroup、Retry、Compaction、Notice）共用 `latestFlowTurn`，避免流程与回复对“最新轮”的判断分裂。

## 性能边界

- 长会话先在原始消息层裁出最新 80 个逻辑行，再构建流程分组；边界过程组整组纳入。
- 运行中超长过程组默认只铺尾部 12 步，展开后查看全部。
- 上翻历史和侧栏拖动期间冻结流式快照；恢复跟随时接续最新帧。
- 纯文本 delta 不触发运行命令全历史扫描，也不刷新右侧轨迹的原始事件账本。

## 实现落点

- `WorkStepsSettings.kt`：显示模式、收起时机、回复保留的独立设置组件。
- `SettingsScreen.kt`：页面路由、Host 偏好读写回调和独立性能页。
- `DshChatModel.TranscriptViewMode`：显示与折叠纯策略。
- `DshChatModel.buildFlowEntries`：按最新轮、运行状态和 `expandedTurns` 决定回复保留。
- `RemoteMessageList.kt`：维护过程组与轮次的手动展开状态。

## 验证

覆盖四档显示、两种收起时机、运行中不提前收起、全部/最终回复、手动展开恢复中间回复、仅 Notice/Retry/Compaction 的新轮次、超长工具窗口和长会话预分组窗口。

`./gradlew :app:testDebugUnitTest` 与 `./gradlew :app:assembleDebug` 均需通过。
