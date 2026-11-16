# 会话长按菜单 ↔ DSH 接口映射

> 依据运行中的 DeepSeek Harness **0.2.2-rc.2**（`@deepseek-ai/dsh`），逐条核对
> `dsh-api-session-controller` / `dsh-api-workspace-controller` 的 `lib/typert.host.js` spec、
> `dsh-client-ui-workspace` 的会话行菜单贡献，以及 `dsh-host-open-in-app` / `dsh-client-ui-open-in-app`
> 的 webServer 路由源码。Android 端实现见 `app/src/main/java/com/dsh/remote/`。

图二菜单（长按会话行）里每一项都改成调用 DSH Host 的真实接口；客户端不再自己维护
置顶/归档状态。

## 1. 传输层

| 项 | 实现 |
| --- | --- |
| Typert unary | `POST /api/<endpoint>`，body `{type:"client-request",rpcId,method,payload:{args:{…}}}`，200 返回 `{result:{ok,value\|error}}`（`DshRpc.callRaw` / `call`） |
| Typert stream | `DshMux.open("workspace/follow", {})`，首帧 `baseline`，后续 `archived`/`pinned` 增量 |
| webServer 普通路由 | `/open-in-app/apps`（GET）、`/open-in-app/open`（POST JSON），同样带签名 cookie 与 `Host` fence（`DshRpc.httpGet` / `httpPostJson`） |
| 挂载前缀 | Remote Gateway 的 `entry.url`（如 `https://dsh.example.com/dsh/`）作为 `baseUrl`，HTTP 与 WS 都保留该前缀 |

`GatewayViewModel.connectAndChat` 把 `baseUrl` 传入 `LiveSession` → `DshMux`/`DshRpc`；
SSH 隧道场景 `baseUrl=null`，沿用 `http://127.0.0.1:<localPort>` + `Host: 127.0.0.1:<remotePort>`。

## 2. 菜单项逐条映射

| 图二菜单项 | DSH 接口 | 线参数 / 返回 | Android 实现 |
| --- | --- | --- | --- |
| 置顶会话 | `workspace/pinSession` | `{request:{sessionId}}` → `{pinnedSessionIds:[…]}`（最近置顶在前） | `LiveSession.pinSession(sid, true)`；`GatewayViewModel.setPinned` |
| 取消置顶 | `workspace/unpinSession` | 同上 → `{pinnedSessionIds:[…]}` | `LiveSession.pinSession(sid, false)` |
| 重命名 | `session/rename` | `{request:{sessionId,title}}` → `{title,seq}` | `LiveSession.renameSession` → 触发 `catalogDirty` 刷新 |
| 分叉会话 | `session/fork` | `{request:{sessionId}}` → `{sessionId}`（子会话） | `LiveSession.forkSession`；按桌面 `increaseTitle` 语义追加 `(1)` 并调用 `session/rename` |
| 复制 Session ID | 无（纯客户端） | `sessionId` 直接写剪贴板 | 与桌面一致：不 retain、不加载历史、不调 Host；toast「Session ID 已复制」 |
| 在应用中打开 | `GET /open-in-app/apps` → `POST /open-in-app/open` | `{apps:[id…]}`；`{app,path}` → 200 `{ok:true}` | `LiveSession.openInAppCatalog` / `openInApp`；`path` 取会话的 `cwd` |
| 在应用中打开（无 host-open-in-app 时） | `session/canOpenWorkspacePath` → `session/workspacePathApplications` → `session/openWorkspacePath` | `true`；`{apps:[{id,name,default,icon}]}`；`{request:{path,application}}` → `{opened:true}` | `OpenApp.viaHost=false` 分支，走桌面原生文件关联 |
| 归档会话 | `workspace/archiveSession` | `{request:{sessionId}}` → `{archivedSessionIds:[…]}`；仍有工作 → `workspace/session-active` | `LiveSession.archiveSession(sid, false)`；拒绝时 UI 弹「停止并归档」 |
| 停止并归档 | `workspace/archiveSession` | `{request:{sessionId,stopActivity:true}}` | `GatewayViewModel.confirmStopAndArchive`，按 Host 的 `details.activity` 列出回合/子代理/任务/提醒 |
| 取消归档 | `workspace/unarchiveSession` | `{request:{sessionId}}` → `{archivedSessionIds:[…]}` | `LiveSession.unarchiveSession`，同时用于 toast「撤销」 |
| 会话列表 | `session/list` | `{_request:{}}` → `{items:[…]}` | `LiveSession.listSessions`；`catalogDirty` 信号触发静默重读 |
| 置顶/归档实时状态 | `workspace/follow` | `baseline`/`replace` 的 `pinnedSessionIds`+`archivedSessionIds`，及 `pinned`/`archived` 增量帧 | `LiveSession.watchWorkspaceState`，断线/代际切换自动重订阅 |

## 3. 与桌面 Web 的行为对齐点

- 菜单顺序：置顶(100) → 重命名(200) → 分叉(300) → 复制 Session ID(450)
  → 在应用中打开(500) → 归档(600)；分隔线位置与 `dsh-client-ui-workspace` 一致。
- 快捷键提示按桌面 macOS 绑定显示：重命名 `⌥⌘G`、分叉 `⌥⌘F`、归档 `⇧⌘A`。
- 归档是**隐藏**而非删除：已归档行收进「📦 已归档」组，点击或长按可取消归档；
  Host 明确不提供 Session 删除接口。
- 归档成功后 toast 带「撤销」+「筛选已归档会话」；取消归档不恢复置顶、不改保存位置。
- 已归档会话不再置顶，也不可直接打开；`workspace/pinSession` 对已归档 id 会拒绝，故菜单隐藏该项。
- `open-in-app` 在 SSH 启动的 Host 上返回空目录（`resolver.ts` 的 `ssh` 判定），菜单会显示「没有可用的应用」；
  此时若 Host 支持桌面原生文件关联，则由 `session/workspacePathApplications` 补齐。

## 4. 验证

```sh
cd dsh-remote-app
gradle --offline :app:compileDebugKotlin :app:compileDebugUnitTestKotlin :app:testDebugUnitTest :app:assembleDebug
```

已通过：`BUILD SUCCESSFUL`，产物 `app/build/outputs/apk/debug/app-debug.apk`。
