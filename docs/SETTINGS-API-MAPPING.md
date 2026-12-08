# 设置页 ↔ DSH 接口映射（实时同步）

> 依据运行中的 DeepSeek Harness（`@deepseek-ai/dsh`，profile=desktop）逐条核对
> `dsh-api-settings-controller`、`dsh-deepseek-account`、`dsh-settings`、`dsh-credentials`
> 的源码与 `docs/subsystems/settings.zh.md`、`docs/subsystems/credentials.zh.md`。
> Android 端实现见 `app/src/main/java/com/dsh/remote/`。

设置页不再是「网关没有设置接口」的只读说明页，而是直接读写 DSH 的配置与账号：

| 分组 | 数据来源 | Android 实现 |
| --- | --- | --- |
| 账号与余额 | `account/getState`、`account/getProfile`、`account/getBalance` | `LiveSession.fetchAccountState` / `fetchAccountDetails`；`DshAccountSnapshot` |
| 通用设置 | `settings/describe`（`hasDocument`/`writable`）+ App 本地缓存偏好 | `LiveSession.fetchDshSettings`；`SessionCache` |
| 模型 | 当前会话 `session/modelCatalog` + `settings/describe` 里 llm* 命名空间 | `GatewayViewModel.modelCatalog` / `currentModel` |
| 插件 | `pluginManager/listBundles`（仅用户自装插件，内置/实验性分组已移除） | `LiveSession.fetchUserPlugins` |
| Agent 预设 | `settings/describe` 里 agent/preset/permission 命名空间 | 同上 |
| DSH 网关 | 当前 `GatewayEntry` + `LiveSession.status` | 原有连接信息 |

## 1. 传输层

| 项 | 实现 |
| --- | --- |
| Typert unary | `POST /api/<endpoint>`，body `{type:"client-request",rpcId,method,payload:{args:{…}}}`（`DshRpc.call`） |
| 事件推送 | `/api/remote.mux` 的 `$events` 流：`{type:"emit", event:"<name>", args:[…]}`（`DshMux.events`） |
| 认证 | 与聊天完全一致：SSH 隧道或 Remote Gateway 换到的签名 cookie + `Host` fence |

## 2. 线格式（当前安装版）

### `settings/describe` → `SettingsDescribeValue`

```json
{
  "writable": true,
  "hasDocument": true,
  "namespaces": [
    {
      "ns": "llm-deepseek",
      "autoGenerate": true,
      "applies": "live",
      "revision": 3,
      "secrets": [{ "path": ["apiKey"], "set": true }],
      "value": { "provider": "deepseek" },
      "base":  { "provider": "deepseek" },
      "user":  { "model": "deepseek-chat" }
    }
  ]
}
```

- `revision` 是单调递增的配置版本；**写回必须带 `expectedRevision`**，过期写会被拒为
  `settings/conflict`，客户端应提示「重新加载」而不是静默覆盖。
- `secrets[].path` 指向被剔除的秘密字段，`set` 只表示「是否配置过」；
  `redactSecrets:true` 下 `value` 里不含明文，**不得把占位符当真值回写**（写秘密用 `credentials/set`）。
- `schema` 是 schemastery 的 `toJSON()` 信封，Android 端只做展示，不执行。

### `account/*`

```text
account/getState   {}                                  → { status: "signed-out" | "credential-stored", links:{usageUrl,topUpUrl}, attempt }
account/getProfile { client:{version,locale,timezoneOffsetSeconds} } → { status:"ready", value:{id,name,contact,avatarUrl?} } | { status:"failed" } | null
account/getBalance { client:{…} }                      → { status:"ready", value:[{currency,balance}], bonusWallets:[{currency,balance}] } | { status:"failed" } | null
```

`null` = 未登录或查询期间凭据变化；`status:"failed"` = 查询失败。
**两种都不是 0 余额**，UI 必须分开呈现（`DshAccountSnapshot` 保留空钱包数组 + `signedIn`）。

### `settings/openSettingsDocument`

无参数，返回 `{ opened: true }`；宿主机用本机文本编辑器打开 profile 的
`cordis.patch.yml`。只在 `hasDocument=true` 且用户主动点击时调用。

## 3. 实时同步

`settings/document-updated` 由 `dsh-api-remotes` 的转发白名单放行（`remote-events.ts`），
到达形态：

```text
{ type: "emit", event: "settings/document-updated", args: ["<ns>", <revision>] }
```

`LiveSession.watchSettingsChanges` 订阅后按以下事件重新 `describe` + 重读账号：

| 事件 | 为什么重读 |
| --- | --- |
| `settings/document-updated` | 配置文档被任何一端改写 |
| `credentials/reference-updated`、`credentials/record-updated` | 「已配置」徽标与秘密解析结果变了 |
| `llm/adapters-updated`、`llm/models-updated` | 模型路由目录变了 |
| `deepseek-account/session-expired` | 账号登录态失效 |
| `agent-preset/selected`、`permission-presets/catalog-changed` | 预设/权限目录变了 |
| `mux.onReconnected` | 断线窗口内事件不重放，重连即视为可能变过 |

防竞态：
- 每次 `describe` 带**代际号**（`settingsFetchGeneration`），旧读结果到达时直接丢弃；
- 写入后不整页重拉，直接用响应里的 namespace view 折入（`settings/update|replace|mutate` 都回 view）；
- 订阅在进入设置页时建立、离开时 dispose（`startSettingsSync` / `stopSettingsSync`），不会因多次进出叠加。

## 4. UI 可见状态

| 状态 | 展示 |
| --- | --- |
| 同步中 | 顶栏下方细进度条 + `同步中…` |
| 已同步 | `已同步 · HH:mm` |
| 别处已更新 | 橙色横幅 + `重新加载` 按钮（保留当前视图，不打断阅读） |
| 离线 | `离线（显示本地快照，可能过期）`，写操作不可用 |
| 无 provider | `当前网关不支持 DSH 设置（无 settings provider）` |
| 未登录 | `未登录（在 DSH Web 设置里登录）`，不显示 0 余额 |
| 余额查询失败 | 显示 `—`，不伪造 0 |

## 5. 尚未接的部分（有意为之）

- **写设置**：本次只做读取 + 展示 + 打开配置文件。字段级编辑需要渲染 schemastery schema
  （下拉/多选/秘密输入），并配 `expectedRevision` 冲突处理；`settings/update` 端点已就绪，
  `DshSettingsSnapshot.Namespace` 已保留 `revision`，下一步可直接接。
- **秘密写入**：必须走 `credentials/set(ref, value)`，值只上行不回读；不能用 settings 回写。
- **登录/登出**：`account/*` 的登录是浏览器授权流（`authorizeUrl` + 轮询 `attempt.phase`），
  Android 端需要在自带浏览器完成后再回 App 轮询，涉及 Intent 回调，另行实现。
