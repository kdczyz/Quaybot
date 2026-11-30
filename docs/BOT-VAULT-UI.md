# 密码箱页 · 补齐功能并与 dsh-bot 密码库对齐

预览：`docs/bot-vault-redesign-preview.html`（浅色 / 深色同屏 + 填入确认弹窗）
静态图：`docs/assets-bot-vault-redesign.png`
实现：`BotSettingsScreen.VaultSettings` · `BotModeClient.vaultStatus/vaultFill` · `GatewayViewModel.fillVaultEntry`

## 参考的页面
沿用 BOT 设置页（上一版重构）的设计语言：40dp 圆形顶栏按钮、18dp 描边卡片、3dp 蓝色竖条小标题、
语义色图标底片、hairline 分隔与深浅色令牌。密码箱用紫色作为分类色。

## 之前只有「列出 + 删除」，现在补齐

| 能力 | 状态 | 说明 |
| --- | --- | --- |
| 记录列表 | 已有 → 重做 | 类型标签、来源、账号、保存/最近使用、填入次数 |
| 统计 | 新增 | 记录数 / 网页 / App 窗口 / 累计填入次数 + 最近一次填入时间 |
| 搜索 | 新增 | 来源与账号关键词，忽略大小写 |
| 筛选 | 新增 | 全部 / 网页 / App 窗口，带数量 |
| 复制账号 | 新增 | 只复制账号；永不复制密码（接口也没有密码） |
| 手动填入 | 新增 | `POST /botmode/api/vault/fill`，把库里的密码直接打进目标 BOT 虚拟屏 |
| 来源核对 | 新增 | 填入前先 `GET /vault/status`，来源已不在库则中止并刷新列表 |
| 填入确认 | 新增 | 明确目标 BOT + 精确来源 + 「填入后按回车」开关，默认不提交 |
| 回执 | 新增 | 成功给绿色「已填入「cs」的虚拟屏（指纹 …）」；失败按错误码给中文原因 |
| 删除 | 已有 → 重做 | 二次确认并说明「所有 BOT 立即失效、密码无法找回」 |
| 边界提示 | 新增 | 未选 BOT / 旧记录缺来源 / 虚拟屏未启动，各自给出下一步 |
| 能力说明 | 新增 | 存 / 用 / 查 / 删 四条通路与插件工具逐条对照 |

## 与插件密码库的对照

插件侧（`dsh-quay-bot`）只暴露三件事给 BOT：`vault_card_create`、`vault_fill`、`vault_status`；
网关对 App 暴露 `/botmode/api/vault/{card,entry,status,fill,list,revoke}`，**没有任何读密码的路由**。

| 插件能力 | App 对应 | 本页表现 |
| --- | --- | --- |
| `vault_card_create`（BOT 发卡片） | 卡片 marker → `GET /vault/card` | 说明「存」由 BOT 发起，App 只取卡，密码不经过对话 |
| `vault_fill`（BOT 填入） | `POST /vault/fill` | 「填入当前 BOT」按钮即同一路由（actor=app） |
| `vault_status`（查存在性） | `GET /vault/status?origin=` | 每次填入前自动核对 |
| `GET /vault/list` | 列表 | 统计 + 搜索 + 筛选 |
| `POST /vault/delete` | `POST /vault/revoke` | 删除 + 二次确认 |
| 审计（vault 进程内 `audit[]`） | 无接口 | 不伪造「使用记录」；页面只说明审计不记内容 |

已知未做（诚实说明）：网关没有审计查询接口，所以 `useCount/lastUsedAt` 仍来自条目本身而不是审计流；
`status` 需要精确 origin（含路径），路径变化时只能重新存卡。

## 错误码 → 中文提示
`no_entry` 库里没有该来源 · `inject_rejected` 虚拟屏拒绝（未聚焦密码框 / 被接管）·
`botscreen_unreachable` 虚拟屏没启动 · `decrypt_failed` 条目损坏 ·
`vault_unreachable` vault 服务没跑；空提示一律回落到网关原文。

## 验证
- `./gradlew :app:compileDebugKotlin` / `:app:testDebugUnitTest` / `:app:assembleDebug` 通过
- 产物 `dist/QuayBot-0.1.8-debug.apk`
- 版式按 360dp 真机宽度复核（抽屉 295dp），条目卡单行信息均做了省略处理
- 未做真机联调：当前没有连接的设备，vault 服务与网关的实跑验证需要装包后在 BOT 模式里点一次「填入」