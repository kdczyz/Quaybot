# QuayBot — Android 端构建与部署

> 对应 SSH / Remote Gateway 两种连接形态。跨端契约是 `GatewayRegistry.encode()` 的 JSON。

## 模块

| 模块 | 文件 | 职责 |
|---|---|---|
| 网关注册表 | `gateway/GatewayRegistry.kt` | SSH/GATEWAY 两类条目，kotlinx-serialization 即跨端 schema |
| 加密存储 | `store/SecureGatewayStore.kt` | EncryptedFile + Keystore；损坏时保留坏文件副本，拒绝空表覆盖 |
| SSH 私钥 | `SshKeyStore.kt` | 加密落盘；连接时解密到私有缓存临时文件，认证后删除 |
| 主机密钥 | `ssh/KnownHostsStore.kt` | TOFU：首次写入私有 known_hosts，公钥变化即拒绝；设置页可重置 |
| HTTP 腿 | `net/GatewayHttpClient.kt` | 根路径探测 + `?token=` 兑换 cookie；`allowInsecureTls` 仅对显式勾选的网关生效 |
| CookieJar | `net/MemoryCookieJar.kt` | 进程内多键索引（authority / host:port / host），支持加密注册表导入导出 |
| WS 腿 | `net/GatewayWebSocket.kt` | `/api/remote.mux` 升级 + 事件流 + isOpen 可观测 |
| Mux | `net/DshMux.kt` | 帧多路复用、`$events` 代际、断线重连（80ms 首跳 + 指数退避） |
| RPC | `net/DshRpc.kt` | Typert 信封；401/403/502 触发链路自愈并重试一次 |
| 局域网桥 | `net/LanBridgeClient.kt` | 可选：远端零依赖 Python 服务 + 手机短连接分片（默认关闭） |
| SSH 连接器 | `ssh/SshTunnelConnector.kt` | 探测 dsh → 幂等拉起/接管 → LocalForwarder → 从远端日志取 token |
| 远端引导 | `ssh/RemoteDshBootstrap.kt` | pid + start-time 防复用；`--port 0`；日志每次清空；adopt 接管 |
| 分层 Test | `gateway/ConnectionTester.kt` | SSH 5 腿 / Gateway 3 腿逐项报告 |
| 会话编排 | `gateway/LiveSession.kt` | follow 流、投影、卡片、作业、目录浏览、插件与账号 |
| 转录 | `gateway/ChatTranscript.kt` | 事件 → 消息行 reducer（流式、工具、重试、压缩） |
| 缓存 | `gateway/SessionCache.kt` | 加密落盘；cursor 增量合并；800 行/会话、64MB 总量上限 |
| UI | `ui/` | Compose 复刻官方页面 |

## 构建

```sh
# 依赖：JDK 17+（CI 用 21）、Android SDK 34
echo "sdk.dir=$HOME/android-sdk" > local.properties

./gradlew :app:assembleDebug        # → dist/QuayBot-0.1.2-debug.apk
./gradlew :app:testDebugUnitTest    # 96 个纯逻辑用例
./gradlew :app:assembleFull         # → dist/QuayBot-0.1.2-full.apk（完整包，关 R8 / 资源压缩）
./gradlew :app:assembleRelease      # → dist/QuayBot-0.1.2-release.apk（R8 minify + shrinkResources）
```

**产物统一目录**：任意 `assemble<Variant>` 完成后，`collectApks` 会把 `app/build/outputs/apk/**` 下所有 APK
收进项目根 `dist/`，扁平命名 `QuayBot-<versionName>-<buildType>.apk`。不再手工 `cp` + 改名，
同名即最新（历史包放 `dist/archive/`，`dist/` 整体已 gitignore）。

- 版本号单一来源：`app/build.gradle.kts` 顶部 `val appVersionName`，改一处即同时作用于 `versionName` 与产物名。
- 单独重新收集：`./gradlew :app:collectApks`（不重新编译）。
- release 正式签名：项目根目录放 `keystore.properties`（已 gitignore），字段见 README。
- 当前 debug APK 约 25MB、full 约 17MB（含 Mermaid 3.2MB / KaTeX 0.6MB 离线资源）。

## 安全加固（本轮）

1. SSH 主机密钥固定（TOFU），不再无条件接受任意主机公钥。
2. SSH 私钥与会话缓存改为 Keystore 加密；私钥只在认证期间短暂解密。
3. 桌面端 `secret_*` 主密钥只在内存使用，不写注册表、不写 cookie 快照。
4. 局域网分片桥接默认关闭，需在设置页显式开启（明文 HTTP，仅限可信内网）。
5. 自签 TLS 改为按网关显式勾选，作用于 HTTP/WS/RPC 三条腿。
6. Mermaid/KaTeX 改内置离线资源 + CSP；移除 JS bridge，转义 `</script>`，禁止网络与本地文件访问。
7. release 开启 R8 并移除 `Log.d/v/i`；清理未使用权限与依赖。

## 关键设计决策

1. **token 纪律**：`launchToken` 只用于兑换 cookie；SSH 模式 token 从远端日志抓取、不落 App 存储。
2. **loopback 零配置**：SSH 模式客户端流量全部走 `127.0.0.1:<localPort>`，DSH fence 对 loopback 放行。
3. **幂等复用**：`establishTunnel` 先探测远端端口已监听则复用，Test 不会在远端堆第二个网关。
4. **Test 透明度**：SSH Test 若新启动远端网关，分腿详情明示副作用。
5. **端口策略**：远端 13080–13180（或自动）、本地随机空闲端口，刻意异于远端防撞。

## 服务端部署（三选一）

```sh
# 1) 初始化
./server/init-dsh-remote.sh --home ~/dsh-remote-home --port 3080

# 2a) SSH 模式：保持 loopback，客户端 SSH 连接会自己拉起网关
# 2b) 内网 TLS：
~/dsh-remote-home/start.sh --tls-cert certs/fullchain.pem --tls-key certs/key.pem --trusted-host dsh.example.internal
# 2c) 公网反代：loopback + trusted-host + Caddyfile 部署到 /etc/caddy/
```

launchd/systemd 单元在 `server/launchd/` 与 `server/systemd/`。