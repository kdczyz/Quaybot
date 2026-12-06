# 主机的二维码与二级添加菜单

本次改动把「添加主机」拆成二级菜单，并给链接方式补上二维码通道。

## 添加主机：先选方式，再填表单

点击左侧主机胶囊的「添加连接」、连接横幅或空态按钮，都会先弹出三选一：

| 入口 | 行为 |
|---|---|
| **SSH 链接** | 打开现有 SSH 表单（用户名/主机/端口 + 密码或私钥），行为不变 |
| **网关连接** | 打开 Gateway 表单，可直接粘贴 `https://…/?token=…` 完整启动链接 |
| **扫码链接** | 打开扫码弹窗；识别后按内容自动判定是网关链接还是 SSH 串，带预填打开对应表单，可直接「添加并连接」 |

扫码弹窗同时支持：

- **相机实时扫描**：CameraX 预览 + ZXing 解码（`ImageAnalysis` 取 RGBA 帧 → `MultiFormatReader`），首次使用申请相机权限；
- **相册导入**：`GetContent("image/*")` → Bitmap → ZXing 解码，无相机或无权限时仍可用；
- 识别成功后只回调一次并自动关闭；关闭弹窗会解绑相机、清空 analyzer。

## 链接方式的二维码

Gateway 表单内新增两个按钮：

- **显示二维码**：把当前解析出的完整链接（URL + token，或 `#k=` 加密链接）渲染成二维码，可复制链接。链接里带明文 token 时，二维码等同于启动凭证，注意不要投屏/截图外传。
- **扫码填入**：打开扫码弹窗，扫到链接后自动回填 URL / Token，或切换到 SSH 模式。

主机（账号）面板里，**Gateway 类型**的主机多了一个二维码图标：点开显示该主机的完整链接二维码；如果该条目拿不到明文 token，则只显示 URL 并注明「二维码不含 token，请使用启动链接」。

## 编辑页扫码重连（不更改设备名）

**编辑 Gateway 设备**弹窗里新增「扫码重连」按钮，用于网关重启、token 轮换后原地换凭证重连：

- 点按钮打开同一个扫码弹窗（相机实时扫描 / 相册导入）；
- 扫到 `?token=` 启动链接 → 回填网关地址与 Token；
- 扫到 `/__dsh/connect?password=` 自托管链接 → 回填网关地址与连接密码（编辑页同时提供连接密码输入框，可显示/隐藏）；
- **设备名输入框完全不动**：回填逻辑走纯函数 `parseReconnectScan()`，它的结果结构 `ReconnectPrefill` 只有 URL / Token / 连接密码三个字段，结构上没有设备名，不能覆盖；保存时设备名仍取编辑框当前值（留空才回退到 URL）；
- 点「保存并重连」后沿用既有 `updateLive()`：改了地址或 token 会清掉旧 cookie 并无缝重连；
- SSH 串、`#k=` 端到端加密链接、无法识别的内容会被拒绝并给出对应提示，不会误改表单。

对应单测在 `QrPayloadTest`：覆盖 token 链接回填、connect 密码回填、SSH/加密/垃圾输入拒绝、空白与额外 query 容错，以及「回填结构不含 name 字段」的断言。

## 两种二维码要分清

| 二维码来源 | 内容 | 谁能用 |
|---|---|---|
| 插件「二维码」页 / 浏览器地址栏 | `https://…/#k=<端到端密钥>` | **只能浏览器**：密钥由网页 shim 做 ECDH 握手，App 拿它当 token 只会得到 401 |
| 插件「安卓 App」页 / `dsh-remote link --app` | `https://…/?token=<app-token>` | **App 可直接扫**：relay 换 `dsh-auth-relay` cookie，并直通 `/api/remote.mux` |

如果扫到的是 `#k=` 链接，App 会提示「这是端到端加密链接（#k=），只能在浏览器打开；App 连接请扫插件「安卓 App」二维码」，不会再误报「凭证过期」。
App 直连通道不是端到端加密（Cloudflare 可见 token），插件里可随时「轮换 App 令牌」。

## 解析规则（`QrPayload`）

| 输入 | 判定 |
|---|---|
| `https://host/?token=…`、带其他 query | gateway，保留原 query，`linkOf()` 不会重复拼 token |
| `https://host/#k=…` | gateway，`encrypted=true`（仅浏览器可用，扫码时给出指引） |
| `ssh://user@host:port`、`user@host:port`、`host:port` | ssh |
| 空串、普通文字、无凭证的 `https://host/` | 非法，扫码时会提示重新扫描 |
| 裸 `example.com`（无 user 无 port） | 判为非法，避免与普通文本混淆 |

## 依赖与构建

新增依赖：`com.google.zxing:core:3.5.3`、`androidx.camera:camera-{camera2,lifecycle,view}:1.3.4`。
Manifest 新增 `CAMERA` 权限与 `<uses-feature android:name="android.hardware.camera" android:required="false"/>`。

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```
