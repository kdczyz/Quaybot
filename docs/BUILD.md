# DSH Remote — Android 端实现（C0/C1 阶段落地）

> 对应 [dsh-remote-connection-plan.md](../dsh-remote-connection-plan.md) 的 SSH / Remote Gateway 两种连接形态，已实现客户端网关注册表 + 连接器 + 分层 Test + Compose UI。iOS 端复用同一套协议与注册表 schema（`GatewayRegistry.encode()` 的 JSON 即跨端契约）。

## 已实现（本轮）

| 模块 | 文件 | 职责 |
|---|---|---|
| 网关注册表 | `app/.../gateway/GatewayRegistry.kt` | 命名连接条目（SSH/GATEWAY 两 kind），kotlinx-serialization，JSON 即跨端 schema |
| 加密存储 | `app/.../store/SecureGatewayStore.kt` | EncryptedFile + Keystore 主密钥；损坏时降级为空表不崩溃 |
| HTTP 腿 | `app/.../net/GatewayHttpClient.kt` | 根路径探测（200/401/302 均算活）+ `?token=` 兑换 cookie；可选信任自签 |
| CookieJar | `app/.../net/MemoryCookieJar.kt` | 进程内 cookie；`invalidate/clear` 支持吊销 |
| WS 腿 | `app/.../net/GatewayWebSocket.kt` | `/api` 升级 + SharedFlow 事件；ready 帧 = 代际建立 |
| SSH 连接器 | `app/.../ssh/SshTunnelConnector.kt` | jsch：远端探测（非交互 PATH 坑→`dshPath` 手填）→ 幂等拉起网关（复用已监听端口）→ 本地端口转发（失败即抛 ≙ ExitOnForwardFailure）→ 从远端日志抓 launch token |
| SSH 私钥导入 | `app/.../SshKeyStore.kt` | 私钥落 `files/ssh-keys/`（私有目录），连接器自动加载 |
| 分层 Test | `app/.../gateway/ConnectionTester.kt` | SSH 5 腿 / Gateway 3 腿逐项报告（学 Hermes "Test checks HTTP and WebSocket legs"） |
| 会话 | `app/.../gateway/GatewaySession.kt` | 状态机 IDLE→CONNECTING→CONNECTED/RECONNECTING/FAILED + JSON 帧收发 |
| UI | `app/.../ui/` | Compose Material3：网关列表、添加 SSH/Gateway 对话框、Test 分腿结果展开、连接/删除 |
| 服务端脚本 | `server/` | `init-dsh-remote.sh`（profile 初始化+启动脚本）、launchd/systemd 单元、Caddyfile（5 条反代规则全落实） |

## 构建

```sh
cd dsh-remote-app
export JAVA_HOME=$(/usr/libexec/java_home -v 21)     # 或 homebrew 路径
export ANDROID_HOME=$HOME/Library/Android/sdk

# gradle wrapper 首次运行（或用系统 gradle 8.9+）
gradle wrapper --gradle-version 8.9
./gradlew assembleDebug
# 产物: app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest          # 4/4 通过
```

本机已验证：`assembleDebug` 产出 18MB APK；`testDebugUnitTest` 4 tests / 0 failures。

## 关键设计决策（对照方案）

1. **token 纪律**：GATEWAY 连接的 `launchToken` 只用于兑换 cookie，`GatewaySession.connect()` 成功 3 秒后自动从注册表清除（`GatewayViewModel.connect`）；SSH 模式 token 从远端 `~/dsh-remote.log` 抓取，不落 App 存储。
2. **loopback 零配置**：SSH 模式客户端全部流量走 `127.0.0.1:<localPort>`，DSH fence 对 loopback 永远放行（已验证），远端零配置。
3. **幂等复用**：`establishTunnel` 先探测远端端口已监听则复用（学 Hermes "reuse the intended service"），Test 不会在远端堆第二个网关。
4. **Test 透明度**：SSH Test 若新启动了远端网关，分腿详情里明示"新启动（本次 Test 在远端拉起了网关）"（学 Hermes 对 Test 副作用的披露）。
5. **自动端口策略**：远端 13080–13180 找空闲、本地随机空闲端口，刻意异于远端（学 Hermes 19119 vs 91119 的防撞设计）。

## 下一轮（M1 上层协议）

- 会话列表/收发 UI（接 `GatewaySession` 的帧流；协议帧格式按总方案 §5）
- `ws` 断线指数退避重连（`ConnectionRecoveryConfig` 同款参数：backoffBase 500ms / factor 2 / max 10s）
- iOS 端（SwiftUI）复用同一注册表 JSON schema 与 WS 协议

## 服务端部署（三选一）

```sh
# 1) 初始化
./server/init-dsh-remote.sh --home ~/dsh-remote-home --port 3080

# 2a) SSH 模式：什么都不用改，保持 loopback；客户端 SSH 连接会自己拉起网关
# 2b) 内网 TLS：
~/dsh-remote-home/start.sh --tls-cert certs/fullchain.pem --tls-key certs/key.pem --trusted-host dsh.example.internal
# 2c) 公网反代：loopback + trusted-host + Caddyfile 部署到 /etc/caddy/
```

launchd/systemd 单元在 `server/launchd/` 与 `server/systemd/`。
