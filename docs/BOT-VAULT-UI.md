# 密码箱页 · 二级菜单重构（站点 → 账号 → 调用记录）

预览：`docs/bot-vault-redesign-preview.html`（上一版单层卡片布局的历史记录）
实现：`BotSettingsScreen.VaultSettings`（重写）· `VaultSiteAvatar.kt`（新增）·
`BotModeClient.vaultUpdateUsername/fetchVaultAudit/mintVaultCard/vaultFill(entryId)` ·
`GatewayViewModel.vaultAudit/updateVaultUsername/mintVaultEditCard`

## 2026-12-02 这版改了什么

页面从「统计卡 + 搜索 + 筛选 + 一堆平铺记录卡」改成两级菜单：

- **第一层 · 站点卡片**：只保留站点头像 + 站点链接，右侧「N 个账号 · 最近填入时间」。
  同一来源的多条账号折成一张站点卡；没有来源的旧记录归入「旧记录：来源未知」一组。
  移除的冗余卡：`所有 BOT 共用` 统计卡、搜索框、全部/网页/App 筛选条、
  `与 dsh-bot 密码库对齐` 能力说明卡。
- **第二层 · 该站点全部账号**（点站点卡进入）：页头是面包屑「‹ 站点列表」+ 头像 +
  完整链接 + 账号数与累计填入；下面每条账号一行（用户名、填入次数、最近时间）。
- **行内展开**：点账号行展开——
  - 调用记录时间线（真实数据，见下）；
  - 动作 chips：填入当前 BOT / 编辑账号 / 改密码 / 复制账号 / 删除（FlowRow 可换行）；
  - 边界提示（未选 BOT / 旧记录缺来源 / 虚拟屏未启动）保留。
- 返回路径：页内「站点列表」面包屑或系统返回键（先收起展开 → 再回站点层 → 再退设置页）。

## 新增能力与通路

| 能力 | 通路 | 说明 |
| --- | --- | --- |
| 站点头像 | `VaultSiteAvatar` | web 来源先取 Google 公共 favicon（2s 超时、按 host 记忆），失败回落「首字母 + 域名哈希色」底片；App 窗口直接首字母 |
| 编辑账号 | `POST /botmode/api/vault/update` → vault `/update` | 只改 `username` 明文元数据（/list 本来就回明文账号），密码不参与、不解密、不重封装 |
| 调用记录 | `GET /botmode/api/vault/audit?entryId=` → vault `/audit` | 读 vault 进程内已有的 `audit[]`（此前一直没有接口）；每条只回 ts/action/actor/botId/error，页面显示最近 8 条 |
| 多账号同源 | vault `/entry` `mode:'new'`；`/fill` 带 `entryId` | 同一站点可存多条账号；手动填入按 entryId 精确指定，bot 工具不带 entryId 时仍取最近使用的那条（行为不变） |
| 改密码 | `POST /botmode/api/vault/card`（App 补卡）→ 原存卡通路 | 卡片带 `targetEntryId` 钉住这条记录，重存即覆盖它的密码；复用聊天卡片同一条端到端加密（RSA-OAEP 包 AES-GCM），独立窗口 + FLAG_SECURE |

## 审计是真实数据（不伪造）

vault 进程本来就在 `~/.vault/state.json` 里记 `audit[]`（`card_create/entry_create/entry_update/
username_update/fill/fill_failed/fill_decrypt_failed/entry_delete`，上限 2000 条），只是此前
没有任何接口暴露它。这一版加了过滤查询：按 entryId 匹配，`card_create` 这类只有 originHash
的早期行也按来源归入。显示为「存入 / 填入 / 填入失败 / 修改账号 …」中文事件名 + actor
（App 手动 / BOT bot_xxx）+ 本地时间；空态文案明确「填入一次后这里会出现时间线」。

## 版本

- APK：`dist/QuayBot-0.1.16-debug.apk`（versionCode 16）
- 网关侧：`dsh- bot` 源码已更新（`modules/api/index.js`、`modules/bot-core/security/vault-client.js`、
  `modules/bot-core/security/vault/server.mjs`、`docs/vault.md`），并已同步部署到
  `~/.dsh/profiles/web/node_modules/dsh-quay-bot/`；`vault.service` 单元路径修正为
  `modules/bot-core/security/vault/server.mjs` 并已重启（实测 `/audit` `/update` 直连 socket 通过）。
- 注意：dsh 主进程在重启前仍加载旧的网关路由模块 —— App 里的「调用记录 / 编辑账号 / 改密码」
  要等 **dsh 重启（或插件重载）后** 才会返回数据；旧路由（列表/填入/删除）不受影响。
  App 对路由缺失有降级提示，不会崩。

## 验证

- `./gradlew :app:compileDebugKotlin` / `:app:testDebugUnitTest`（358 通过，含新增
  `vault audit update mint-card and fill-with-entryId` 回归）/ `:app:assembleDebug` 通过
- vault 直连 socket 实测：`/health` 正常；`/audit?entryId=` 返回真实轨迹；
  `/update` 改名 → list 变更 → 还原，审计新增两条 `username_update`
- 未做真机联调：填入与 FLAG_SECURE 弹窗需装包后在 BOT 模式里走一遍
