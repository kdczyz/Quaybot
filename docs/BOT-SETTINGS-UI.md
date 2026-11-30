# BOT 设置页 · 布局与视觉重构

预览：`docs/bot-settings-redesign-preview.html`（浅色 / 深色同屏对照，含重构说明）
静态图：`docs/assets-bot-settings-redesign.png`
实现：`app/src/main/java/com/dsh/remote/ui/screens/chat/BotSettingsScreen.kt`

## 目标
1. 移除界面里的机器人图标（Material `SmartToy` glyph）。
2. 用聊天区已有的 clay bot 动态形象承担「身份」。
3. 重新梳理层级、密度与分隔，压掉重复信息，底部让开悬浮账号胶囊。

## 关键改动

| 区域 | 改法 |
| --- | --- |
| 顶部栏 | 关闭 / 返回、刷新改为 40dp 圆形软按钮；标题 21sp 700 + 「网关 · 虚拟屏 · 任务」副标题；加载态在刷新按钮原位换成转圈（右端不再左右跳动）；底部 hairline 分隔 |
| 主卡 | 62dp 动态形象（径向色晕 + 右下呼吸状态点，状态驱动 idle / working / blocked，眨眼与表情沿用 `BotAvatarView` 调度器）；名字 17sp 700；状态胶囊 + 模型胶囊 + 角色一行；右侧 26dp 圆形进入按钮，整卡可点进入概览 |
| 分组 | 小标题加 3dp 蓝色竖条；卡片 18dp 圆角 + 1dp hairline 描边；行间分隔线左缩进 59dp 与文字对齐 |
| 行 | 34dp 语义色图标底片（蓝 / 青 / 琥珀 / 紫 / 灰），图标不再使用机器人；行高 ≥60dp；右侧接实时状态：虚拟屏（运行中 / 已冻结 / 待接管 / 未启动）、任务（`3/5 启用`）、密码箱（`12 条`） |
| 安全区 | HOME 底部 104dp、其它子页 92dp 尾部净空，悬浮胶囊不再压住「系统与网关」 |
| 反馈 | 页面切换 180ms 淡入；错误文案由裸红字改为警示条 |
| 概览页 | 「选择 BOT」纯色圆点 → 静态形象；「当前 BOT」卡头部加形象 + 运行中胶囊 |
| 主题 | 语义色（蓝 / 青 / 琥珀 / 紫 / 灰 / 运行 / 警示 / 危险）全部随浅深色主题切换，深色用更亮一档 |

## 设计令牌
- 分类色（浅 / 深）：`#3B7BFF`/`#5B8DFF`、`#12A594`/`#2BBFAB`、`#E08A00`/`#F2A33C`、`#8B5CF6`/`#A78BFA`、`#64748B`/`#94A3B8`
- 状态色：运行 `#1FA97A`/`#35C893`，警示 `#E08A00`/`#F0A83C`，危险 `#E5484D`/`#FF6B6E`
- 正文与底色继续复用 `TextWhite` / `TextGray` / `SurfaceWhite` / `BorderLight` / `ChipBg`，不新增硬编码正文色

## 验证
- `./gradlew :app:compileDebugKotlin` 通过
- `./gradlew :app:testDebugUnitTest` 通过
- `./gradlew :app:assembleDebug` 通过，产物 `dist/QuayBot-0.1.8-debug.apk`
- 版式约束按真机 360dp 宽复核：抽屉宽 295dp、行内文字可用宽约 126dp，副标题已按此长度收敛（避免省略号截断）