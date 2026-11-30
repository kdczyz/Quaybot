# 会话聊天页：倒置列表 + 窗口化 + 增量流式

本文记录 2026-11-30 对会话聊天页（`RemoteMessageList` / `BotRoomTranscriptView`）的滚动与渲染重构：
把「切会话卡顿」和「内容渲染卡顿」按同一条思路解决 —— **让渲染管线只承担视口附近那一小段工作**。

## 1. 先纠正一个前提

本项目是 **Android 原生 Jetpack Compose**，不是 DOM/WebView：
`LazyColumn` 本身已经是虚拟列表（只组合可视区 + 少量缓冲），不存在「一次性创建几千个节点」。

所以真正吃掉帧时间的是另外三件事：

| 真实痛点 | 旧实现 | 后果 |
|---|---|---|
| 切会话定位 | 进会话标记 + `scrollToItem(total-1)` + 反复 `dispatchRawDelta` 补溢出 | 长回复会话先落在中段再被拖到底，肉眼可见闪跳；3 次以上 relayout |
| 流式吐字 | 每 50ms 把整条回复交给一个 `Text` 全量 measure | 5k 字回复每秒重排 20 次，滚动手势掉帧 |
| 行模型规模 | 每次渲染泵都按全量 `flowEntries` 拍平、算每轮尾行/引用图 | 会话越长，每帧固定开销越大 |

## 2. 方案映射（业界做法 → 本项目落地）

| 通用方案 | 本栈对应实现 | 落点 |
|---|---|---|
| 虚拟列表 | `LazyColumn` + 稳定 `key` + `contentType`（原有） | `RemoteMessageList` |
| **列表倒置** | `LazyColumn(reverseLayout = true)` + 数据 `asReversed()` | 主会话列表 & BOT 群聊列表 |
| 分页懒加载 | 已有 `session/page`；新增 **UI 侧窗口化**（首屏 80 条，滑到最旧端 +80 再翻页） | `chatMessageWindowStart` |
| 媒体占位 | 附件按 `width/height` 比例撑开（原有） | `AttachmentPreview` |
| 高度缓存 | **不硬缓存高度**，改为「稳定前缀 / 活跃尾段」拆分（见 §4） | `streamingStablePrefix` |
| 首帧瞬移 | 倒置后 `LazyListState` 初值 `(0, 0)` 就是底部，**零滚动指令** | `ChatReplicaScreen` 沿用 `remember(sessionId)` |

### 2.1 倒置为什么能同时解掉两件事

`reverseLayout = true` 后布局原点在**底边**：

- 索引 0 = 最新一条，状态初值 `(0, 0)` 天然停在最新内容上 —— 切会话不需要 `scrollToItem`，
  也不需要「先跳再补溢出」，长回复（几千像素）同样一次到位；
- 新消息插在索引 0、末条流式长高都从底边向上长，视口本身不动 —— 不再有 `dispatchRawDelta` 抢滚动锁；
- 上翻历史 = 滚向索引最大端，等价于正序列表的「到底加载更多」：
  先扩窗口（本地、零网络），窗口到底再 `live.loadMoreHistory()`，加载后阅读位置不跳。

### 2.2 索引语义的四处连带修改

倒置不是加一个参数就完事，所有「第几条」都要跟着换：

1. `tailEntryIdxByTurn` 由「每轮最后一个」改为「展示序里第一次出现该轮」——交付卡/引用图仍挂在回复下方；
2. 前沿条目（运行计时 / 审批卡 / 提问卡）**声明在消息行之前**，倒置后它们压在视觉最底部，
   与正序时「跟在末尾」等价；
3. 锚点回调减去 `leadingItemCount` 才是 `displayEntries` 下标；
4. `contentPadding` 的 top/bottom 需要交换（倒置下 layout 起点是底边）。

## 3. 窗口化：进会话只拍平最新一段

`ChatMessageWindowInitial = 80`，滑到最旧端按 `ChatMessageWindowStep = 80` 增长，
到顶且远端还有历史时再翻页。窗口只决定「拍平多少行」，不改变远端 follow 窗口。

群聊视图同样倒置：卡片（求助/审批/提问）在最底、消息按新→旧、房间信息卡落到视觉最顶部，
并且 `key` 去掉下标后缀（`rmsg-${id}`）—— 倒置下新消息落在索引 0，带下标的 key 会让整屏身份每来一条就错位。

## 4. 为什么不做「高度硬缓存」

Flutter/RN 的 `itemExtent` / `getItemLayout` 那套在 Compose 里没有等价物：
`LazyList` 不缓存 item 高度，滚回来的行照样重新 measure；而用 `Modifier.height(px)` 钉死高度，
在窄屏/横屏/字号变化/长按选中展开时会直接裁切文本。

替代做法是把「重排成本」压到最小：

- **流式文本拆两段**：`text.substring(0, streamingStablePrefix(text))` 是稳定前缀（最后一个空行之前），
  参数不变 → Compose 跳过 measure；每帧只重测最后一段。没有空行时切点 0，退化为整段（与旧行为等价）。
- **落定后走 MdCache**：Markdown 块解析 LRU 60、锁外解析、单条上限 200 块（原有）。
- **窗口化 + 前缀缓存**：`DshChatModel.buildFlowEntries` 在最后一条真实 User 消息处切分复用历史（原有），
  UI 侧再叠窗口，让每帧固定开销与会话长度脱钩。

## 5. 读历史时冻结增量

倒置列表里索引 0 的消息继续长高会把**上方内容整体顶动**（正序列表不会）。
所以：用户上翻离开最新端即 `autoFollow = false`，`items` 冻在上一次快照，回到最新端或自己发消息时解冻。
顺带把侧栏拖动期间的流式重组也一起冻住（原有行为保留）。

## 6. 验证

- 纯函数单测：`isInvertedListAtLatest` / `chatMessageWindowStart` / `streamingStablePrefix` /
  `chatJumpArrowBottomPx`（`ChatScrollBottomTest`）。
- `./gradlew :app:testDebugUnitTest`：全量通过。
- `./gradlew :app:assembleDebug`：产物 26MB，可安装。
- 真机观察点（需要设备）：切会话首帧是否直接落在最新一条、上翻历史是否不跳位、
  长回复流式时列表是否还能跟手、箭头显隐是否与「是否在最新端」一致。

## 7. 回滚

改动集中在三个文件，`git revert <commit>` 即可整块回滚，无数据迁移、无协议变更。