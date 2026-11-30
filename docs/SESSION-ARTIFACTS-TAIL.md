# 会话尾部产物区（产物卡挂在哪、为什么不消失）

对应设置：无（默认行为）。相关入口：`TurnDeliverablesTail`、`TurnStackedImageDeck`、
`DshChatModel.artifactsTailTurn`、`RemoteMessageList.kt` 里的 `session-artifacts-tail` 条目。

## 现象与根因

改造前：产物卡（交付文件 + 改动文件）由 `tailEntryIdxByTurn` 找到「该轮最终回答所在条目」，
**塞进同一个 `itemsIndexed` 条目内部**，并且过滤条件写死 `entryTurn == latestTurn`。

两个独立缺陷：

1. **显示在会话结果上方**。对话列表是倒置列表（`reverseLayout = true`，索引 0 = 最新 =
   视觉最底部）。倒置只反转**条目顺序**，而条目内部多子组件的排布是
   `LazyListMeasuredItem` 对每个 placeable 取 `mainAxisLayoutSize - offset - size` ——
   也就是「先铺的子组件贴底」。于是先铺回答、后铺产物卡 = 产物卡跑到回答**上面**。
2. **后续会消失**。`entryTurn == latestTurn` 只在「最新一轮」成立；下一轮一开始
   （`latestTurn` 变大），上一轮的产物整块消失。

## 现在的结构

```
LazyColumn(reverseLayout = true) 索引 0 = 最下
├─ running 计时条            (index 0)
├─ 审批卡 / 交互卡 / BOT 卡
├─ session-artifacts-tail   ← 产物区，固定 key
└─ 消息条目（新 → 旧）        ← itemsIndexed(displayEntries)
```

- **独立条目**：产物卡与引用图由 `item(key = "session-artifacts-tail")` 承载，
  位置完全由行索引决定 —— 永远在最新回答**下方**、审批与卡片**上方**。
  条目内部只有一个根 `Column`，上下顺序正常，不再受倒置排布影响。
- **固定 key**：`SessionArtifactsTailKey`。新一轮开始、流式吐字、切换 `latestTurn`
  都只是原地更新内容，条目不被回收重建，不会闪、不会消失。
- **挂哪一轮**：`DshChatModel.artifactsTailTurn(candidates, hasVisible)` 取
  「仍然有可显示内容的最大轮次」：
  - 本轮产物出来 → 挂本轮；
  - 下一轮开始但还没产出任何东西 → **继续挂上一轮**（这就是「持续存在」）；
  - 新一轮真的交付了新产物 → 原地切到新一轮，同一条目、不重建。
  「有可显示内容」= 交付文件 / 改动文件 / 写入产物任一非空（`hasRenderableArtifacts`），
  只有图片的轮次也算 —— 图片由堆叠图片卡片画出来。
- **引用图**：同样只在尾部显示，取尾部那一轮（`ReferencedImageMemo`）。

## 掉帧治理（同一处改动里做的）

- 引用图提取此前是 `remember(flowEntries, …)` 里对**全部历史**助手回复重扫三条正则，
  流式时 20fps 触发。现在：
  - 只算尾部那一轮（历史完全不碰）；
  - 助手文本按 `item === cached` 恒等判断，只有正在写的那一条会重新提取；
  - 交付物（present / producedPaths）按对象恒等单独缓存；
  - 先用 `looksLikeImageAnswer`（纯子串）筛候选轮次，不做正则。
- 交付文件下载回调 `downloadPresentedFile` 用 `remember` 记住一次，列表每帧重组不再
  重新构造闭包。

## 验证

- `SessionArtifactsTailTest`：尾部轮次选取（新轮无产物时保留旧轮、新轮有产物时切换、
  忽略 turn ≤ 0）、`hasRenderableArtifacts`、`collapsesToSummary`、`toolCallSummarySuffix`、
  `liveWindow` 窗口、长轨迹默认不展开、`looksLikeImageAnswer`、`ReferencedImageMemo` 合并去重。
- `./gradlew :app:testDebugUnitTest`（306 项全绿）、`./gradlew :app:assembleDebug` 通过。

## 已知取舍

- 历史轮次的产物不再就地铺在会话中间（此前也只显示最新一轮）。历史产物仍可从
  `BotArtifactsSheet` / 产物面板查看。
- 尾部只挂一轮。若需要「本轮 + 上一轮」并排，把 `artifactsTailTurn` 换成返回列表即可，
  条目结构不变。