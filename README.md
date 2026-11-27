<div align="center">
  <img src="./docs/images/logo.jpg" alt="QuayBot" width="220" />
</div>

# QuayBot（Android）

把你的 **DeepSeek Harness（DSH）** 装进口袋：通过 SSH 隧道或 Remote Gateway 直连，在手机上复刻官方对话页的会话、流式回复、工具轨迹、交互卡片、设置与插件管理。

<div align="center">

![Platform](https://img.shields.io/badge/platform-Android-green.svg)
![Version](https://img.shields.io/badge/version-0.1.1-blue.svg)
![Kotlin](https://img.shields.io/badge/Kotlin-2.0.20-7F52FF.svg?logo=kotlin&logoColor=white)
![SDK](https://img.shields.io/badge/SDK-34-orange.svg)
![License](https://img.shields.io/badge/license-MIT-blue.svg)

</div>

> [!NOTE]
> 本项目仅用于连接你自有或已获授权的 DSH 主机。

## 效果展示

<table>
  <tr>
    <td align="center"><b>对话页</b><br><img src="./docs/images/chat.png" alt="对话页" width="200"></td>
    <td align="center"><b>工具轨迹</b><br><img src="./docs/images/traces.png" alt="工具轨迹" width="200"></td>
    <td align="center"><b>主机监控</b><br><img src="./docs/images/host-stats.png" alt="主机监控" width="200"></td>
  </tr>
  <tr>
    <td align="center"><b>设置中心</b><br><img src="./docs/images/settings.png" alt="设置中心" width="200"></td>
    <td align="center"><b>Bot 表情（15 种）</b><br><img src="./docs/images/bot-avatar-moods.png" alt="Bot 表情" width="200"></td>
    <td align="center"><b>Grok 眼环引擎</b><br><img src="./docs/images/bot-avatar-grok.png" alt="Grok 眼环引擎" width="260"></td>
  </tr>
</table>

## 核心特性

- **两种连接形态**：SSH 托管隧道（自动探测并幂等拉起远端 `dsh web`）或 Remote Gateway 直连（HTTP + WebSocket + Host fence），断线自动重连。
- **官方对话页一比一**：会话列表 / 文件夹 / 置顶 / 归档 / 搜索，流式文本、思考块、工具调用轨迹、交付卡片、斜杠指令与 Skill 浮层，切换会话 0ms 秒开。
- **会呼吸的 Bot 形象**：Compose 原生绘制（不依赖 WebView），48 点眼环 + 15 种表情 + 弹簧形变，随 agent 轨迹自动切换思考 / 执行 / 等待 / 完成状态；支持内置画廊与自定义 JSON 导入。
- **完整设置与插件**：DSH Schemastery schema 动态渲染，模型发现、凭据、插件市场、账号登录、Agent 预设一应俱全。
- **安全优先**：Keystore 加密存储凭据与会话缓存、SSH 主机密钥 TOFU、自签 TLS 按网关显式授权、Markdown / Mermaid / KaTeX 全离线渲染。

## 快速开始

### 环境要求

- JDK 17+（CI 使用 21）
- Android SDK 34
- Gradle Wrapper（仓库已内置，无需单独安装 Gradle）

### 安装与构建

```bash
git clone https://github.com/kdczyz/public-bot.git
cd public-bot
echo "sdk.dir=$HOME/android-sdk" > local.properties

./gradlew :app:assembleDebug      # 生成 app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest  # 运行纯逻辑单元测试
```

### 连接 DSH

1. 安装 APK 并打开 QuayBot，进入 **设置 → DSH 网关** 添加连接。
2. 选择连接形态：
   - **SSH**：填写主机、端口、用户与私钥；App 会自动探测并幂等拉起远端 `dsh web`，流量走 `127.0.0.1:<localPort>`。
   - **Remote Gateway**：填写网关地址与 token；token 仅用于兑换 cookie，不落盘。
3. 点击「测试连接」逐项查看 SSH 5 腿 / Gateway 3 腿的诊断结果，通过后返回会话页即可开始对话。

> [!TIP]
> 首次连接成功后，App 会自动同步 DSH 设置与会话列表；凭据、私钥与会话缓存均使用 Android Keystore 加密落盘。

## 进阶配置

### 构建变体

| 变体 | 命令 | 说明 |
|---|---|---|
| Debug | `./gradlew :app:assembleDebug` | 日常开发，约 22MB（含离线 Mermaid 3.2MB / KaTeX 0.6MB） |
| Release | `./gradlew :app:assembleRelease` | 开启 R8 `minify` + `shrinkResources`；缺省回退 debug 签名 |

### Release 正式签名

在项目根目录放 `keystore.properties`（已 gitignore）：

```properties
storeFile=/absolute/path/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

### 安全模型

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

<details>
<summary>项目架构</summary>

```text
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

</details>

## 文档

- [构建与部署](./docs/BUILD.md)
- [Bot 形象模块（Image-bot / Grok 引擎）](./docs/BOT-AVATAR.md)
- [逐轮故障复盘（真机日志 → 根因 → 修法）](./docs/DELIVERY.md)
- [会话菜单 API 映射](./docs/SESSION-MENU-API-MAPPING.md) / [设置 API 映射](./docs/SETTINGS-API-MAPPING.md)
- `server/`：远端初始化脚本、launchd/systemd 单元、Caddyfile

## CI

`ci/github-actions-android.yml` 是 Actions 配置模板；复制到 `.github/workflows/android.yml` 即可启用。推送 workflow 文件需要给 gh token 追加 `workflow` 权限：

```bash
gh auth refresh -s workflow
```

## 已知限制

- 协议对齐 DSH `0.2.2-rc.2` 的 Typert/projection schema，无版本协商；服务端升级可能造成部分面板解析失败。
- 局域网桥接为可选实验能力（默认关闭）；默认路径是 SSH 隧道或 TLS 直连。
- 仅 `zh` 文案，尚未接入 Android 资源本地化。
- 单元测试集中在解析 / 合并层；网络层（mux / RPC / 桥接）仍以真机回放验证为主。

## 贡献指南

欢迎提 Issue 描述复现步骤（附上 DSH 版本与连接形态），或直接提交 PR：

1. Fork 仓库并创建特性分支；
2. 保持 `./gradlew :app:testDebugUnitTest` 全部通过；
3. 在 PR 中说明改动动机与验证方式。

## 开源协议

本项目基于 MIT 协议开源，详见 [LICENSE](./LICENSE)。
