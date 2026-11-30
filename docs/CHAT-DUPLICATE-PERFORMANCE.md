# 聊天页重复气泡与长会话性能修复

## 重复气泡结论

截图对应的 Host 会话 `session-967d8922-d164-410f-ae13-a04a1933dc28` 已核对原始记录：

- `agent/inbox/spliced` seq=3：一条 prompt 进入 `next-turn`；
- seq=5：同一项被 claim；
- `user/message` seq=8：同文本、同图片、同 requestId 的真实消息只有一条。

所以不是一次点击产生两次有效模型请求。底部重复项来自 App 的本地乐观发送投影：队列占位消失后，乐观项重新可见；若真实行经 snapshot / 旧缓存回灌时缺少 requestId，原有精确配对就无法撤下它，最终形成“正常位置一条真实气泡 + 列表末尾一条乐观气泡”。

## 修复

### 消息身份与配对

- `LiveSession.mergedItems`：requestId 优先；真实行没有 requestId 时，才允许唯一内容候选 + 时间范围兜底。
- 增量 event、snapshot、缓存合并、孤儿复核共用同一套配对约束。
- 真实行带有另一个 requestId 时，不按文本清理或隐藏本次发送。
- 多个同内容 attempt 同时在途时不猜 FIFO，防止连续发送两条“继续”互相误配。
- 队列占位也只按 requestId 精确回收；无 requestId 时仅回收唯一内容候选。

### 缓存

`SessionCache` 新增持久化：

- `rpcId`：重连/缓存回灌后仍能消重；
- `attachments`：保留图片尺寸、附件 id、文件名与文件回执，避免退化为“1 张图片”摘要；
- `inlineImageRefs`：保留回复中的图片引用。

旧缓存仍可读；新增字段缺省时走兼容逻辑。

## 性能与冗余

1. **窗口前移到分组之前**：先按最新 80 个逻辑行裁原始消息，再构建 `FlowEntry`。落在窗口边界的连续工具/思考组会整组纳入，不显示半组。
2. **运行命令事件驱动**：纯文本/思考 delta 不再调用 `publishRunningCommands()` 扫描全部历史；仅工具、回合、快照、作业事件刷新。
3. **冻结真正生效**：上翻历史或拖动侧栏时不再通过 `collectAsState` 订阅每个原始帧；恢复跟随时一次应用最新快照。
4. **侧栏按真实事件版本刷新**：`ChatTranscript.durableVersion` 不随文本 delta 变化；右侧栏不再逐字复制原始事件并重建轨迹。
5. **回复叶子降载**：Vault 标记先做子串预检，卡片提取延迟到非流式；稳定前缀 String 在切点不变时复用。
6. **主题对象复用**：消息列表的 Material colorScheme 按 `light` 记忆，键盘/padding 动画不重复创建。
7. **移除无效旧通道**：旧 `_chat` / `__ITEMS__` 信号在源码中没有任何订阅者，已从每个渲染帧的泵中删除；会话目录仍由独立 `catalogDirty` 通道刷新。

## 验证

- 新增重复投影测试：缓存缺 requestId、稳定 key 兜底、旧消息不误配、不同 requestId 不互配。
- 新增窗口测试：最新逻辑行、完整边界过程组、短会话。
- 新增侧栏版本测试：文本 delta 不增加 durableVersion，真实 assistant 事件增加。
- `./gradlew :app:testDebugUnitTest` 全量通过。
- `./gradlew :app:assembleDebug` 生成独立 APK。

## 真机验收点

当前环境没有连接的 Android 设备，帧率提升需以真机为准：

- 忙时发送带图消息，正常位置和列表底部合计只能有一条用户气泡；
- 连续两次发送相同文本，两条都必须保留并分别执行；
- 切出再切回、断线重连后不得复活旧乐观气泡；
- 上翻历史时流式内容不推挤当前阅读位置，回到底部后接续最新内容；
- 长会话流式、展开侧栏、打开右侧轨迹时观察滚动跟手程度。
