# Bot 形象模块（open-bot-avatar）

对话页顶部居中悬浮一个 bot 形象（无边框、无文字，只有形象本身，大小约为原卡片的 2/3），
形象定义与表情/动作取自桌面端 **Desktop/Image-bot（Avatar Forge）** 项目
（open-bot-avatar 的独立复刻实现，MIT，同一条 `body.path + eyes` 契约）；
在 Compose 里**原生绘制**（不走 WebView），并移植了它的**六参数眼睛形变 + 表情池自动轮询**。
它的**动作状态由 agent 回复轨迹驱动**，空闲时由状态表情池自动轮换表情（详见下文）。

![悬浮形象](assets-bot-avatar-module.png)

> 完全透明悬浮：形象是纯 `Canvas` 绘制，没有卡片、边框、底色或投影（早期版本有一层
> `Modifier.shadow` 的圆影，看起来像"背板"，已移除）。它浮在页面之上，背后就是页面本身。

## 动画与表情

原生动画引擎（`AvatarPose` + 每帧 `withFrameNanos`，只触发重绘、不触发重组）：

- **待机**：呼吸式上下漂浮（约 0.9Hz）+ 随机眨眼（每 2~3.5s）+ **随机小动作**：
  左右看 / 点头 / 弹跳 / 歪头 / 抖一抖 / 拉伸 / 开心一下，每 2.5~6.5s 随机触发一次。
- **思考**：漂浮加快 + 眼睛上抬并左右扫视；**执行**：更快的漂浮 + 轻微摆动。
- **等待 / 确认**：眼睛压成细缝、几乎不动；**完成**：开心弧眼 + 快速弹跳回弹。
- **眼睛表情**：胶囊（中性）、开心弧 `∩`（happy/done）、细缝（waiting/blocked）、眨眼线、
  视线偏移（lookX/lookY）、睁大（thinking）；几何与上游一致（EYE_W=4、EYE_H=11×scale、HAPPY_ARC）。

![表情与动作](assets-bot-avatar-expressions.png)

## 自动轮询表情 / 动作（Image-bot）

调度器（`BotScheduler`）把「业务状态」与「动画节奏」解耦，**不需要任何交互就会自己换表情**：

| 状态 | 表情池 | 轮换间隔 | 眨眼间隔 |
|---|---|---|---|
| idle | neutral / happy / curious / wink / shy / sleepy | 3.2–6.8s | 2.2–3.8s |
| thinking | curious / skeptical / focused / confused | 3.5–7.0s | 2.4–4.2s |
| working | focused / smug / joy / neutral | 2.8–5.5s | 1.9–3.2s |
| waiting | bored / sleepy / shy / curious | 3.8–7.2s | 2.8–4.8s |
| blocked | sad / confused / angry | 2.4–4.8s | 2.2–3.6s |
| done | joy / love / happy / wink | 2.0–4.2s | 2.0–3.4s |

- 表情切换走 **420ms 指数缓动**（先快后慢），中途再切从当前形变继续；
- 另有独立眨眼定时器（偶发连眨）与 7–14s 一次的随机「逗一下」瞬时表情（1.6s 后弹回）；
- 16 种表情（neutral/happy/joy/love/surprised/curious/skeptical/wink/sleepy/bored/sad/angry/focused/confused/shy/smug）
  全部是**六参数眼睛形变**（arc / slit / wide / star / lid + tilt + wink + glint），不是换图；
- 身体另有状态节拍：呼吸、开心弹跳、爱心心跳、思考歪头、工作视线跳动、等待叹气、阻塞感叹号、完成粒子绽放。

![Image-bot 表情](assets-bot-avatar-moods.png)

## 轨迹胶囊与顶部渐变

形象**下方**一枚实时轨迹胶囊（透明背板、随内容出现/消失，空闲时自动隐藏只剩形象）。
胶囊**锚定顶部中间**：宽度/高度变化时以顶中为锚点对称过渡（`animateContentSize` +
`Alignment.TopCenter`，480ms 减速曲线，先快后慢），全程不抖动：

- 收起态最多展示 10 个字符（超出省略号）；**点击气泡**后原地放大（最大 320dp、最多 4 行）
  显示全部内容，4 秒后自动收起；连接异常时点击仍为重试；

- 任务进行时实时显示当前轨迹：`调用工具 · <当前命令/工具>`、`思考中…`、`排队中…`、`等待确认…`、`已完成`；
- 连接相关通知也在这个胶囊里展示：`正在连接网关…`（带 spinner）、`连接失败 · 点击重试`（点击即重试）、
  `请先添加主机` 等；
- 连接异常时胶囊边框变红、可点击重试；顶栏不再重复显示连接横幅，避免和形象重叠。
- 出现/消失为淡入淡出（无缩放），配合顶中锚定的尺寸动画，不产生位移抖动。

页面顶部新增**渐变虚化层**：消息滚动到顶栏 / 形象后面时，从页面底色到透明柔和过渡
（`Brush.verticalGradient`，156dp），形成毛玻璃式消隐。

## 输入框按钮重构（参考样式）

- `+`：浅灰实心圆、无描边、深色加号；
- 模型胶囊：小圆角灰底，前置「M」小徽标 + 模型名，点击打开模型选择；
- 麦克风：纯图标（展开输入时无圆形底色）；
- 发送：圆形按钮，可发送时为主色蓝 + 白色 ↑，空输入时为柔和蓝灰 + 灰箭头；
- 运行中的「插话 / 排队」双通道按钮、停止按钮保留原有交互。

![输入框](assets-inputbar-refresh.png)

## 内置形象

![画廊](assets-bot-avatar-gallery.png)

## 结构

| 位置 | 作用 |
|---|---|
| `ui/screens/chat/BotAvatarCatalog.kt` | 从 `Desktop/Image-bot/gallery` 生成的 16 个内置定义（自动生成，勿手改） |
| `ui/screens/chat/BotAvatarModel.kt` | 轨迹信号 → 状态映射、配色/材质/体积偏好、SharedPreferences 持久化 |
| `ui/screens/chat/BotAvatarRender.kt` | Image-bot `pose.ts / eyes.ts / scheduler.ts` 的 Kotlin 移植：16 种表情配方、六参数眼睛轮廓、状态节拍、表情池节奏 |
| `ui/screens/chat/BotAvatarView.kt` | **原生 Compose 渲染器 + 调度器**：六参数眼睛逐点混合、自动轮询表情/眨眼/随机逗弄、身体呼吸弹跳；画廊原生网格 |
| `ui/screens/chat/BotAvatarModule.kt` | 顶部居中悬浮形象 + 自定义面板 |
| `ui/screens/chat/BotAvatarStateTest.kt` | 轨迹→状态映射与自定义 JSON 校验单测 |

> 早期版本用 WebView 跑上游 canvas 渲染器（`assets/web/open-bot-avatar.js`），但真机上该机的
> System WebView 无法执行脚本、形象与画廊全白。现改为原生绘制，**彻底不依赖 WebView / JS / canvas**，
> 任何设备都能显示；形象仍是 open-bot-avatar 的定义与眼睛几何（EYE_W=4、EYE_H=11×scale、HAPPY_ARC）。
> `assets/web/*` 与 `tools/build-bot-avatar-bundle.sh` 仅为历史/参考保留，运行时不再加载。

## 轨迹 → 动作映射

`BotAvatarSignals` 由 `LiveSession` 的实时投影推导（`GatewayApp` 里组装），
`deriveAvatarState()` 映射到 open-bot-avatar 的六个状态：

| agent 轨迹 | 信号 | 形象状态 |
|---|---|---|
| 无活动 | 全部 false | `idle` 待命（开心） |
| 回复流式进行、无工具 | `running` | `thinking` 思考中 |
| 有命令 / 待办执行（`runningCommands` / `todos.inProgress`） | `running & working` | `working` 执行中 |
| 等待审批 / 未结算提问卡（`approvals` / `cards`） | `blocked` | `blocked` 等待确认 |
| 排队 / 建连中（`queuedItems` / 连接中） | `waiting` | `waiting` 等待中 |
| 一轮结束（running 由真变假） | 瞬时 | `done` 已完成（开心，2.6s 后回 idle） |
| 连接/运行异常 | `error` | `blocked` |

`working`/`thinking` 时，顶部会以轨迹细节（当前命令或待办）驱动其状态与配色。

## 自定义形象

点击悬浮形象打开自定义面板：

- **内置形象**：23 个（上游 examples + gallery），原生网格缩略图点选即切换；
- **主体 / 眼睛配色**：预设色板 + 十六进制自定义；
- **材质**（flat / fluffy）、**体积**（depth 0–14）、**跟随视线**；
- **导入自定义 JSON**：粘贴 open-bot-avatar `version:1` 定义（可在官方编辑器
  https://dominikscholz.github.io/open-bot-avatar/ 生成），应用后优先于内置形象。

偏好存 `SharedPreferences("dsh_bot_avatar")`，明文（非敏感）。

## 渲染与安全

形象是纯 Compose `Canvas` 原生绘制：`androidx.core.graphics.PathParser` 把 `body.path` 解析成
`android.graphics.Path` 后填充，眼睛按上游几何（竖胶囊 / 开心弧）用 `Canvas` 画；不涉及
WebView、JS、网络或本地文件访问，天然离线、无额外攻击面。偏好只存本地 `SharedPreferences`。

## 重新生成（上游更新后）

只需重新生成内置定义（原生渲染不再需要打包 JS 渲染器）：

```sh
# 拉取上游并构建，然后重生成 23 个内置定义
OPEN_BOT_AVATAR_DIR=/path/to/open-bot-avatar node tools/gen-bot-avatar-catalog.mjs
```

上游新增/修改画廊后，`BotAvatarCatalog.kt` 会自动带上新定义。

## 排障：形象/画廊一片空白（已解决）

真机上曾出现形象与画廊全白：该机的 Android System WebView 无法执行打包后的
`open-bot-avatar.js`（画布渲染器），`window.BotAvatarHost` 从未定义 —— 无论用外部
`file://` 脚本还是内联脚本都一样（页面本身能加载但脚本不跑）。

最终改为**原生 Compose 绘制**（见 `BotAvatarView.kt`）：不再加载任何 WebView 内容，
用 open-bot-avatar 的定义与眼睛几何直接画布绘制，彻底规避 WebView 兼容性，形象必定显示。
几何与上游一致（`renderAvatarSvg` / `HAPPY_ARC` / `EYE_W·EYE_H`），外观与官方静态 SVG 基本一致。
