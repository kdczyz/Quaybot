# 深浅色（深色 / 浅色 / 跟随系统）

设置位置：`设置 → 个性化 → 外观`（对应 `ui-theme.preference`，本地持久化为 `ui_appearance`）。

## 结论：一个根因，两个症状

| 症状 | 根因 | 修复 |
| --- | --- | --- |
| 手机切深/浅色时 App 闪退（或「闪一下」重开） | `MainActivity` 的 `configChanges` 没声明 `uiMode`，系统切深浅色会**销毁并重建 Activity**：整棵 Compose 树连同 WebSocket / SSH 隧道 / 虚拟屏 / 输入法锚点全部拆掉重来 | `AndroidManifest` 给 `MainActivity` 补 `uiMode`，改为自行处理配置变化，Activity 不再重建 |
| 用着 App 时系统深浅色改不动界面 | ① 本地外观默认值写死成 `light`；② DSH 服务端 `ui-theme.preference` 每次设置同步都被当成权威值覆盖本地，本机选的「跟随系统」被旧值回声反复改回浅色 | 外观默认改为 `system` + 老装机一次性迁移；服务端值只在**真的变化过**（桌面端改的）时才采纳 |

## 主题流水线（唯一真相）

```
DshSettingsSnapshot.normalizeAppearance()   // 脏值 -> system
        │
DshSettingsSnapshot.mergeAppearance()       // 服务端回声不覆盖本机选择
        │
DshTheme.paletteFor(prefs, systemDark)      // 纯函数：light / dark / system -> Palette
        │
SideEffect { DshTheme.apply(...) }          // 组合提交后才写全局调色板
        │
MaterialTheme(colorScheme) + BgBlack/TextWhite/...   // 同一份 palette
```

- **绝不在组合函数体里写 Compose 状态**。`DshTheme.palette` 是全局 `mutableStateOf`，之前
  `setContent { DshTheme.apply(...) }` 在组合期直接写它，深浅色切换（一次全树重组）时正是
  「组合期状态被并发修改」类异常的触发点。现在改成：
  - `onCreate` 进入组合**之前**先 `apply` 一次（首帧就是对的颜色，深色手机不再闪白）；
  - 组合内只用 `SideEffect` 在提交后同步，`apply` 内部对 `prefs` / `palette` 做相等短路，不会自激。
- MaterialTheme 与 `BgBlack` 等自绘颜色**都读同一份全局 palette**，换肤是一次原子翻转，
  不会出现「背景已变深、文字还浅」的中间帧。
- 系统栏图标（时间/电量/手势条）由 `applySystemBarAppearance(palette.isLight)` 跟随界面深浅色，
  edge-to-edge 下不会出现深色界面配深色图标。

## 为什么不重建 Activity

`AndroidComposeView.onConfigurationChanged` 会把新的 `Configuration` 交给
`ProvideAndroidCompositionLocals` 注册的观察者，`LocalConfiguration` 随之更新，
`isSystemInDarkTheme()` 就地重组（Compose 1.7.2 字节码已核对：
`AndroidComposeView.onConfigurationChanged -> configurationChangeObserver.invoke(config)`）。
因此声明 `uiMode` 后，系统切深浅色会：

1. 不重建 Activity —— 连接、会话、草稿、滚动位置原地保留；
2. 一次重组换肤 —— 秒生效，无需重开 App。

代价：Activity 的 Android 主题不会跟着 `values-night` 换。所以 `themes.xml` / `values-night/themes.xml`
只负责 Compose 接手之前那一帧的窗口底色（`#F5F6F7` / `#000000`），界面本体全部由 Compose 绘制。

## 三档语义

| 档位 | 值 | 行为 |
| --- | --- | --- |
| 浅色 | `light` | 固定浅色，无视系统 |
| 深色 | `dark` | 固定深色，无视系统 |
| 跟随系统 | `system` | 严格跟着手机深/浅色，切换即时生效（默认档） |

非法值（`null` / 空串 / 脏值 / 大小写差异）一律回落 `system`，不会停在「哪档都不亮」的灰态。

## 深色配色：纯黑系（OLED 省电）

深色不是「深灰底」，而是**纯黑画布 + 深灰卡片**：页面底 #000000 让 OLED 像素完全熄灭，
卡片/面板用一档深灰衬出来，边界再靠 1dp 描边勾勒（纯黑底上阴影不可见，不能靠阴影分层）。

| 语义令牌 | 深色值 | 用途 |
| --- | --- | --- |
| `BgBlack` | `#000000` | 页面/画布底、输入栏外遮罩、终端/浏览器页面底 |
| `SurfaceWhite` | `#161619` | 卡片、底部弹窗、输入栏外框、菜单、列表项面板 |
| `BubbleGray` | `#202024` | 次级填充、助手气泡、强调胶囊、激活态底 |
| `ChipBg` | `#1F1F23` | chip、标签、小色块、按钮底 |
| `PreviewGray` | `#1E1E22` | 预览占位块 |
| `CodeBg` | `#111113` | 代码/命令块底（比卡片更深一档） |
| `BorderLight` | `#2A2A2F` | 卡片与控件描边（分层关键） |
| `SessionActiveGray` | `#2C2C31` | 会话选中态 |
| `BubbleBlue` | `#12304F` | 用户气泡/主色容器（低亮度蓝，省电） |
| `TextWhite` | `#F2F2F5` | 主文字 |
| `TextGray` | `#9A9AA5` | 次文字 |
| `LinkBlue` | `#4C9AFF` | 链接/主操作 |

层级关系：`BgBlack < CodeBg < SurfaceWhite < PreviewGray ≈ ChipBg < BubbleGray < SessionActiveGray < BorderLight`。

- MaterialTheme 的 `background` / `surface` 映射到 `BgBlack`，`surfaceContainer*` 映射到 `SurfaceWhite`/`BubbleGray`，
  `outline` / `outlineVariant` 映射到 `BorderLight`——未显式指定颜色的 Material 组件也落在同一层级里。
- 组件里不再写死深色值：深色分支统一读上述令牌（`DshTheme.colorSchemeFor` 与自绘颜色共用同一份调色板）。
- 启动窗口（`values-night/themes.xml`）同步为 `#FF000000`，冷启动首帧也是纯黑。
- 单测 `ThemeModeTest` 断言：页面底为 `#000000`、卡片为可见的深灰（红通道 0x12–0x30）、
  `BgBlack < SurfaceWhite < ChipBg/BubbleGray/BorderLight`，且 Material 配色映射一致。

## 与服务端 `ui-theme` 的关系

单测锚定的合并规则（`DshSettingsSnapshot.mergeAppearance`）：

| 服务端 | `ui_appearance_server_seen` | 结果 |
| --- | --- | --- |
| 无 `preference` | 任意 | 用本机值 |
| 与上次同步一致（回声） | 一致 | 保留本机选择 |
| 与上次同步不同（桌面端改过） | 不同 | 采纳服务端并记下新值 |

## 回归清单

1. 手机切深色 → App 不闪退、不重开，界面立刻变深，系统栏图标转亮。
2. 手机切浅色 → 同上反向。
3. 设置里选「深色」，手机保持浅色 → 界面固定深色；切系统色不变。
4. 设置里选「跟随系统」，手机切深色 → 界面跟深。
5. 杀进程重进 → 仍是上次选择；老版本升级后默认「跟随系统」。
6. 深色系统下冷启动 → 不会先闪一屏白（窗口底色纯黑 `#000000`）。
7. 图表（Mermaid）与公式（KaTeX）随深浅色换主题，不残留深色底。

单测：`app/src/test/java/com/dsh/remote/ui/screens/chat/ThemeModeTest.kt`（12 例，覆盖归一、三档解析、
服务端合并、迁移与全局 palette 同步）。