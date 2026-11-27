# QuayBot（Android）

用手机接管自己的 **DeepSeek Harness（DSH）** 实例：通过 SSH 隧道或 Gateway 直连，复刻官方对话页的会话、流式回复、工具轨迹、交互卡片、设置与插件管理。

> 仅用于连接你自有 / 已获授权的 DSH 主机。

## 功能

- **两种连接形态**：SSH 托管隧道（自动探测并拉起远端 `dsh web`）、Remote Gateway 直连（HTTP + WebSocket + Host fence）
- **会话**：列表 / 文件夹 / 置顶 / 归档 / 重命名 / 分叉 / 搜索；断线重连与增量同步，切换会话 0ms 秒开
- **对话**：流式文本、思考块、工具调用轨迹、重试与上下文压缩状态、交付产物卡片
- **会话栏滚动**：每次进入/切换会话瞬时落在最新内容（不跑滚动动画）；上滑离开底部时输入框正上方浮出「回到底部」箭头，点击柔和滚回最新内容（含长回复撑出视口的末项补齐）
- **官方卡片一比一**：`userQuestions` / `actionCards` / `todos` 投影，支持提问、计划审查、审批、行动卡
- **输入**：附件/图片上传、排队与插话（steer）、斜杠命令、模型与思考深度、权限预设
- **设置**：DSH `settings/describe` 的 Schemastery schema 动态渲染；模型发现、凭据、插件市场、账号登录
- **宿主能力**：目录浏览/建目录（`directoryPicker` 或桌面版终端降级）、后台作业看板、主机资源监控
- **Bot 形象**：对话页顶部居中**完全透明悬浮**的 bot 形象（下方实时轨迹胶囊，展示调用工具/思考/排队/等待确认与连接/重试通知）（形象与表情/动作取自 Desktop/Image-bot（Avatar Forge），**Compose 原生绘制、不依赖 WebView**，并**自动轮询 Grok 引擎 15 种表情（48 点眼环 + 弹簧形变）**）：待机呼吸漂浮 + 随机眨眼 + 随机小动作（左右看/点头/歪头/弹跳/拉伸/开心），并随 agent 回复轨迹切换思考/执行/等待确认/完成状态；支持内置画廊、配色 / 材质 / 体积自定义与导入自定义形象 JSON
- **Markdown**：表格、代码高亮、Callout、折叠块、Mermaid、KaTeX（全部离线资源）

## 架构

```
app/src/main/java/com/dsh/remote/
├── net/        DshMux（/api/remote.mux 多路复用）、DshRpc（Typert RPC）、
│               GatewayHttpClient（token→cookie）、MemoryCookieJar、LanBridgeClient（可选）
├── ssh/        SshSession（jsch）、SshTunnelConnector、LocalForwarder、RemoteDshBootstrap、
│               KnownHostsStore（主机密钥固定）
├── gateway/    LiveSession（连接/会话/投影编排）、ChatTranscript（事件 reducer）、
│               DshCards、DshSettingsSnapshot、DshDeliverables、SessionCache
├── ui/         GatewayViewModel、Compose 屏幕（会话栏/对话页/输入栏/设置/卡片）
└── store/      SecureGatewayStore（EncryptedFile + Keystore）
```

协议：WS 帧 `open/item/end/cancel`；每个连接代际以 `$events` 的 `ready` 帧确立；会话走 `session/follow`（snapshot / event / assistant-stream）；卡片走 `session/projections`；其余为 `POST /api/<endpoint>` 的 Typert 信封。

斜杠指令按内核版本自适应：`commands/list` 拉目录，`commands/execute`（`{agentId, line, submittedAttachments[]}`，无附件也要发空数组）执行；仅当网关回 `404 not found` 时回退到旧内核的 `session/command`。旧实现对 0.2.x 网关固定打 `session/command`，会得到 `HTTP 404 from /api/session/command: not found`（界面显示「指令失败」），指令发不出去。

`/` 浮层与输入分派对齐官方两个来源（`dsh-client-ui-commands` order=1 + `dsh-client-ui-skill` order=2）：

| 输入 | 去向 | 端点 |
|---|---|---|
| `/file` `/model` `/permission` `/feedback`（无参数） | 本地弹窗 | — |
| 目录内的服务端指令（`commands/list`，含插件命令） | 执行指令 | `commands/execute` |
| 用户可调用 Skill（`skills/list`，官方按 order=2 混排在浮层里） | 作为普通用户消息发送（服务端把词边界 `/名称` 识别为 skill 手势并注入 `<skill_content>`） | `session/prompt` |
| 目录里没有的 `/token` | 同普通消息（官方 `matchEnter` 未命中即按普通发送） | `session/prompt` |

上下文压缩（`compaction/start|summary|end`）也进聊天轨迹：与工具调用同一种行式（行首 SVG 图标 + 标题 + 「·」+ 摘要 + 折叠箭头），摘要取 `summary` 的文本块，条数取 `shadowedSeqs.length`、tokens 取 `shadowedTokenCount`；手动 `/compact` 与自动压缩都显示，失败（`compaction/end.error`）用红色并汉化原因。右侧「轨迹」同步出现 COMPACTED 记录。

指令失败提示分两类：传输层失败（`RpcError` / `ProtocolException`）才显示「指令发送失败：…」；服务端 handler 返回 `kind:"error"`（如 `/compact` 认为剩余历史太小）显示「指令已送达」的结论，并按已知文案汉化（`CommandResultText`），避免把服务端结论误读成发不出去。

浮层每次打开都会按 1.2s 节流刷新 `commands/list` + `skills/list`（`commands/change`、`agent-preset/selected`、`plugin-manager/changed` 事件也会让目录失效），所以刚 `/skills import` 进来、或刚启用的插件命令无需重连即可出现在列表里。指令因缺参数失败时会把 `/名称 ` 回填进输入框，补完参数回车即可。

## 构建

要求：JDK 17+（CI 用 21）、Android SDK 34、`local.properties` 指向 SDK。

```sh
echo "sdk.dir=$HOME/android-sdk" > local.properties
./gradlew :app:assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest  # 纯逻辑单测
```

release 构建默认开启 R8（`minify` + `shrinkResources`）。若需要正式签名，在项目根目录放 `keystore.properties`（已 gitignore）：

```properties
storeFile=/absolute/path/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

缺失时 release 会回退到 debug 签名，仅用于本机验证。

## 安全模型

| 面 | 现状 |
|---|---|
| 网关注册表 / token / 密码 | `EncryptedFile`（Android Keystore AES256-GCM） |
| SSH 私钥 | 加密落盘；连接时解密到私有 cache 同名临时文件，认证后立即删除 |
| SSH 主机密钥 | TOFU：首次写入私有 `known_hosts`，之后公钥变化即拒绝；设置页可重置 |
| 会话缓存 | 加密落盘；单会话 800 行 / 目录总 64MB 上限，超出按时间淘汰 |
| 自签 / 内网 CA | 仅对连接里显式勾选「允许自签名 TLS 证书」的网关放松校验 |
| 桌面会话 `secret_*` | 只在内存使用，**绝不落盘**（不写注册表、不写 cookie 快照） |
| LAN 分片桥接 | 默认关闭（设置页可开）；桥接为明文 HTTP 且转发会话 cookie，仅限完全可信内网 |
| WebView（Mermaid/KaTeX） | 完全离线资源 + CSP + `securityLevel:'strict'`，无 JS bridge，禁止网络/file/content 访问与混合内容 |
| 日志 | release 移除 `Log.d/v/i`；token 在诊断输出中打码 |

## 已知限制

- 协议对齐 DSH `0.2.2-rc.2` 的 Typert/projection schema，无版本协商；服务端升级可能造成部分面板解析失败
- 局域网桥接为可选实验能力；默认路径是 SSH 隧道或 TLS 直连
- 仅 `zh` 文案，尚未接入 Android 资源本地化
- 单元测试集中在解析/合并层；网络层（mux/RPC/桥接）仍以真机回放验证为主

## CI

`ci/github-actions-android.yml` 是 Actions 配置模板；复制到 `.github/workflows/android.yml` 即可启用。
推送 workflow 文件需要给 gh token 追加 `workflow` 权限：`gh auth refresh -s workflow`。

## 目录

- `docs/DELIVERY.md`：逐轮故障复盘（真机日志 → 根因 → 修法）
- `docs/BUILD.md`：构建与部署
- `docs/BOT-AVATAR.md`：Bot 形象模块（Image-bot / Grok 引擎、48 点眼环、轨迹→动作映射、重新生成）
- `tools/`：`build-bot-avatar-bundle.sh` / `gen-bot-avatar-catalog.mjs` 等资源再生成脚本
- `docs/SESSION-MENU-API-MAPPING.md` / `SETTINGS-API-MAPPING.md`：协议映射
- `server/`：远端初始化脚本、launchd/systemd、Caddyfile