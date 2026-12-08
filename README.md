<div align="center">

<img src="./docs/images/logo.png" alt="QuayBot Logo" width="160" />

<h1>QuayBot</h1>

<p><strong>随时随地掌控你的 DeepSeek Harness（DSH）。</strong><br/>
面向远端 AI Agent 编排的开源原生 Android 客户端——集零暴露 SSH 隧道、Remote Gateway 多路复用、多 BOT 团队协作、远端虚拟屏与宿主机实时监控于一身。</p>

<p>
  <a href="https://github.com/kdczyz/Quaybot/releases"><img src="https://img.shields.io/badge/version-0.1.41-2563EB?style=flat-square" alt="Version" /></a>
  <img src="https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Platform" />
  <img src="https://img.shields.io/badge/Kotlin-2.0.20-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin" />
  <img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose" />
  <img src="https://img.shields.io/badge/SDK-26%20~%2034-F97316?style=flat-square" alt="Android SDK" />
  <a href="./LICENSE"><img src="https://img.shields.io/badge/license-MIT-10B981?style=flat-square" alt="License" /></a>
</p>

<p>
  <strong>简体中文</strong> ·
  <a href="./README.en.md">English</a> ·
  <a href="./README.ja.md">日本語</a>
</p>

<p>
  <a href="#为什么选择-quaybot">核心价值</a> •
  <a href="#核心特性">核心特性</a> •
  <a href="#连接方式对比">连接方式</a> •
  <a href="#系统架构">系统架构</a> •
  <a href="#快速开始">快速开始</a> •
  <a href="#安全模型">安全模型</a> •
  <a href="#相关文档">相关文档</a>
</p>

</div>

---

> [!NOTE]
> 本项目仅用于连接你自有或已获明确授权的 DeepSeek Harness（DSH）主机。

## 为什么选择 QuayBot

在工作站或服务器上运行 AI 编程与研究 Agent 非常高效，但一旦离开工位就会面临现实痛点：手机浏览器切后台容易断开 WebSocket、移动端难以阅读复杂的工具轨迹与代码 Diff、为了远程查看进度还得额外暴露公网端口。

**QuayBot** 将完整的 DSH 桌面级控制面装进你的手机：

- **离开电脑，依然一切尽在掌控** —— 随时审批工具调用、审查代码变更 Diff、在任务运行中实时插话或排队追加指令，长任务完成或需要介入时第一时间收到系统通知。
- **无需暴露公网端口** —— 通过 SSH 托管隧道自动拉起远端 `dsh web`，全部流量经 `127.0.0.1` 回环转发；也可按需直连受 TLS 保护的 Remote Gateway。
- **安全与稳定优先** —— 全链路 Android Keystore 加密存储、SSH 主机密钥 TOFU 固定、前台长连保活，以及 100% 离线 Markdown / Mermaid / KaTeX 渲染。

---

## 核心特性

### Agent 对话与会话编排
- **桌面级工作区**：完整支持会话列表、文件夹分组、置顶、归档与全局搜索；借助本地加密缓存实现切换会话 `0ms` 秒开。
- **富信息流式体验**：实时呈现流式回复、可调推理强度的思考块（Thinking Effort）、工具调用轨迹、代码变更 Diff 与交付物卡片、`/` 斜杠指令及 Skill 浮层。
- **运行中实时介入**：Agent 执行过程中支持 **插话（Interject）/ 排队（Queue）** 双通道输入与一键停止，并可直接远程浏览宿主机目录。

### BOT 团队模式、虚拟屏与产物收发
- **多 BOT 协作空间**：经同源 `/botmode/api/...` 通道对接 `dsh-quay-bot` 插件，支持多 BOT 团队分组、群聊协同、自定义角色指令及独立模型绑定；网关未安装插件时，BOT 页可直接一键安装该插件最新版。
- **可交互远端虚拟屏**：侧栏实时预览并操控远端桌面画面，支持横竖屏切换、触控手势与键盘输入。
- **网关产物收发面板**：支持文本、Markdown、代码与图片在线预览，单文件流式下载，一键打包导出 ZIP（含 `manifest.json`），以及从手机本地上传文件直接发送给 BOT。
- **下载进度与一键打开**：产物下载实时显示进度条，并在通知栏同步进度；完成后通知可一键「打开」已下载文件，可在设置中自选下载目录（SAF，无需存储权限）。

### 宿主机监控与后台保活
- **实时系统指标**：右侧栏集中展示宿主机 CPU、内存、磁盘占用、开机时长、Token 消耗统计与 Agent 实时轨迹时间线。
- **熄屏不断联通知**：轻量前台保活服务（`DshKeepAliveService`）防止 Android 冻结后台 WebSocket 连接，确保及时送达**任务完成、审批等待、提问交互与异常中断**通知。

### 原生动态 Bot 形象
- **100% Compose 原生绘制**：彻底摆脱 WebView 开销与空白异常，纯 `Canvas` 移植 Grok 引擎核心——48 点闭合眼环、三缓冲阻尼弹簧、15 种程序化表情、12 套黏土色板与轨道粒子动效。
- **轨迹驱动的鲜活状态**：随 Agent 实时信号自动在 `idle`、`thinking`、`working`、`waiting`、`blocked`、`done` 之间自然过渡。
- **深度个性定制**：内置 19 款画廊形象，支持手动 3D 拖拽预览、HSV 调色盘、橡皮泥质感开关与自定义 JSON 导入。

### 完整设置中心与离线渲染
- **动态 DSH 控制面板**：原生渲染 DSH Schemastery 设置，一站式管理模型发现、Provider 凭据、插件市场、账号登录与 Agent 预设。
- **全离线富文本引擎**：内置离线 Markdown、Mermaid 流程图与 KaTeX 数学公式渲染，零外部网络请求。

---

## 连接方式对比

根据你的网络环境选择合适的接入方式：

| 模式 | 适用场景 | 是否需要公网端口 | 传输与鉴权机制 | 诊断能力 |
|---|---|---|---|---|
| **SSH 托管隧道** | 家用主机、NAT 后工作站、零暴露高安全需求 | **不需要**（仅需 SSH） | JSch SSH + 本地回环转发（`127.0.0.1:<localPort>`）；自动探测并幂等拉起/接管 `dsh web` | SSH 5 腿逐项诊断 |
| **Remote Gateway** | 反向代理或内网 TLS 部署（如 Caddy） | 可选（内网或 TLS 反代） | HTTP + WebSocket（`/api/remote.mux`）直连与 Host Fence；启动 token 仅兑换 cookie，绝不落盘 | Gateway 3 腿逐项诊断 |

两种模式均支持指数退避自动重连，并可在多个已保存主机间自由切换。

---

## 系统架构

```mermaid
flowchart LR
    subgraph Android["QuayBot (Android / Jetpack Compose)"]
        UI["Compose UI\n对话页 · BOT 团队 · 虚拟屏 · 设置"]
        VM["GatewayViewModel & LiveSession\n事件 Reducer · SessionCache"]
        NET["传输层\nDshMux (WS) · DshRpc (HTTP) · BotModeClient"]
        SEC["安全存储\nAndroid Keystore (AES256-GCM) · TOFU known_hosts"]
        UI <--> VM
        VM <--> NET
        VM <--> SEC
    end

    subgraph Transport["连接链路"]
        SSH["SSH 托管隧道\nJSch + LocalForwarder -> 127.0.0.1"]
        GW["Remote Gateway\nTLS / 反向代理 + Host Fence"]
    end

    subgraph Host["远端 DSH 宿主机"]
        DSH["dsh web\n/api/remote.mux · /api/*"]
        BOT["dsh-quay-bot 插件\n/botmode/api/* · 宿主机监控 · 产物"]
        DSH <--> BOT
    end

    NET --> SSH --> DSH
    NET --> GW --> DSH
```

<details>
<summary><strong>源码目录与通信协议</strong></summary>

```text
app/src/main/java/com/dsh/remote/
├── net/        DshMux（/api/remote.mux 多路复用）、DshRpc（Typert RPC）、
│               GatewayHttpClient（token -> cookie）、MemoryCookieJar、LanBridgeClient（可选）
├── ssh/        SshSession（JSch）、SshTunnelConnector、LocalForwarder、RemoteDshBootstrap、
│               KnownHostsStore（TOFU 主机密钥固定）
├── gateway/    LiveSession（连接/会话/投影编排）、ChatTranscript（事件 reducer）、
│               BotModeClient、DshCards、DshSettingsSnapshot、DshDeliverables、SessionCache
├── notify/     DshKeepAliveService（前台连接保活）、DshNotificationManager
├── ui/         GatewayViewModel、Compose 页面（对话页 / 侧边栏 / Bot 形象 / 虚拟屏 / 设置）
└── store/      SecureGatewayStore（EncryptedFile + Android Keystore）
```

**通信协议**：WebSocket 多路复用帧采用 `open` / `item` / `end` / `cancel`；每个连接代际以 `$events` 的 `ready` 帧确立；会话流走 `session/follow`（`snapshot` / `event` / `assistant-stream`），交互卡片走 `session/projections`，其余控制操作通过 `POST /api/<endpoint>` 的 Typert 信封完成。

</details>

---

## 快速开始

### 环境要求

- **JDK 17+**（CI 环境使用 JDK 21）
- **Android SDK 34**（`minSdk 26` / Android 8.0+）
- **Gradle Wrapper**（仓库已内置，无需额外安装 Gradle）

### 源码构建

```bash
git clone https://github.com/kdczyz/Quaybot.git
cd Quaybot
echo "sdk.dir=$HOME/android-sdk" > local.properties

# 构建 Debug APK -> app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleDebug

# 运行单元测试
./gradlew :app:testDebugUnitTest
```

### 快速连接

1. 安装 APK 并打开 **QuayBot**，进入 **设置 → DSH 网关** 添加主机。
2. 选择 **SSH**（填写主机、端口、用户名、私钥）或 **Remote Gateway**（填写网关 URL 与启动 token）。
3. 点击 **测试连接** 逐项验证链路状态，通过后返回会话页即可开始对话。

> [!TIP]
> 首次连接成功后，App 会自动同步 DSH 设置与历史会话列表。所有凭据、SSH 私钥与本地缓存均基于 Android Keystore 加密存储。

---

## 构建变体与正式签名

| 变体 | 命令 | 说明 |
|---|---|---|
| **Debug** | `./gradlew :app:assembleDebug` | 日常开发构建，约 22 MB（内置离线 Mermaid 3.2 MB / KaTeX 0.6 MB 资源） |
| **Release** | `./gradlew :app:assembleRelease` | 开启 R8 `minify` + `shrinkResources` 并移除 `Log.d/v/i`；未配置签名时默认回退 debug 签名 |

如需正式签名发布，请在项目根目录创建 `keystore.properties`（已加入 `.gitignore`）：

```properties
storeFile=/absolute/path/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

> [!NOTE]
> 需要配置远端服务端？开箱即用的初始化脚本、`systemd` / `launchd` 服务单元及 `Caddyfile` 反代模板均位于 [`server/`](./server/) 目录。

---

## 安全模型

| 防护面 | 安全机制 |
|---|---|
| **网关注册表 / Token / 密码** | 基于 Android Keystore（`AES256-GCM`）驱动的 `EncryptedFile` 加密落盘。 |
| **SSH 私钥** | 加密持久化；仅在握手认证瞬间解密至私有缓存临时文件，认证结束后立即销毁。 |
| **SSH 主机密钥** | **TOFU**（首次信任）固定至私有 `known_hosts`；公钥异常变更即拒绝连接，可在设置页手动重置。 |
| **会话缓存** | 加密存储；单会话上限 800 行、总容量上限 64 MB，超出按时间自动淘汰。 |
| **自签 / 内网 CA 证书** | 放宽 TLS 校验严格隔离在显式勾选「允许自签名 TLS 证书」的单个网关内。 |
| **桌面会话 `secret_*`** | 仅在内存中使用，**绝不落盘**（不写入注册表或 cookie 快照）。 |
| **LAN 分片桥接** | 可选实验能力（默认关闭）；采用明文 HTTP 并转发会话 cookie，仅限完全可信内网使用。 |
| **WebView（Mermaid / KaTeX）** | 100% 离线内置资源 + 严格 CSP + `securityLevel: 'strict'`，无 JS Bridge，彻底禁止网络/本地文件/混合内容访问。 |
| **日志脱敏** | Release 构建自动剥离 `Log.d/v/i`；诊断输出中的 token 自动打码。 |

---

## 技术栈

- **语言与界面**：Kotlin `2.0.20`、Jetpack Compose（BOM `2024.09.02`）、Material 3
- **网络与 SSH**：OkHttp `4.12.0`（HTTP + WebSocket）、JSch（`com.github.mwiede:jsch:0.2.17`）
- **并发与序列化**：Kotlinx Coroutines `1.8.1`、Kotlinx Serialization JSON `1.7.2`
- **安全存储**：AndroidX Security Crypto（`EncryptedFile` / Android Keystore）

---

## 相关文档

- [构建与部署指南](./docs/BUILD.md)
- [对话工作步骤的显示档位（简洁/标准/详细/不展示工具调用）](./docs/CHAT-TRANSCRIPT-DISPLAY.md)
- [深浅色主题（深色 / 浅色 / 跟随系统，切换不重建 Activity）](./docs/THEME-DARK-MODE.md)
- [Bot 形象模块（Image-bot / Grok 引擎）](./docs/BOT-AVATAR.md)
- [逐轮故障复盘（真机日志 → 根因 → 修法）](./docs/DELIVERY.md)
- [会话菜单 API 映射](./docs/SESSION-MENU-API-MAPPING.md) / [设置 API 映射](./docs/SETTINGS-API-MAPPING.md)
- [`server/`](./server/) — 远端初始化脚本、`launchd` / `systemd` 单元与 `Caddyfile`

### 持续集成（CI）

将 [`ci/github-actions-android.yml`](./ci/github-actions-android.yml) 复制到 `.github/workflows/android.yml` 即可在 GitHub Actions 启用自动单元测试与 APK 构建。使用 `gh` 推送 workflow 文件前，请确认 token 已启用 `workflow` 权限：

```bash
gh auth refresh -s workflow
```

---

## 已知限制

- **协议版本对齐**：当前对齐 DSH `0.2.2-rc.2` 的 Typert / projection schema，暂未引入运行时版本协商；服务端升级可能导致部分面板解析需要同步适配。
- **局域网桥接**：属于实验性可选能力（默认关闭），建议优先使用 SSH 隧道或 TLS 网关。
- **应用内本地化**：目前 Android 应用内 UI 文案仅支持简体中文（`zh`），尚未接入多语言字符串资源。
- **测试覆盖范围**：自动化单元测试聚焦于状态归约、解析、形象几何与核心逻辑；网络传输层（mux / RPC / 桥接）以真机回放验证为主。

---

## 参与贡献

欢迎提交 Issue 或 Pull Request！反馈问题时请附上 DSH 版本、连接模式（SSH / Gateway）及复现步骤。

1. Fork 本仓库并创建特性分支；
2. 确认所有单元测试通过：`./gradlew :app:testDebugUnitTest`；
3. 发起 Pull Request，说明改动动机与验证过程。

---

## 开源协议

本项目基于 **MIT License** 开源，完整条款见 [LICENSE](./LICENSE)。
