# 附件气泡与预览 · 上传的图片/文件直接显示

参考效果：用户气泡里不再写「1 张图片 / 1 个文件」，而是像豆包那样直接铺图片缩略图和文件卡
（文件图标 + 文件名 + `DOC · 133 KB`）；输入栏里的待发送附件点一下就预览。

预览：`docs/attachment-bubble-preview.html`（深色 / 浅色同屏 + 输入栏 + 图片预览）
静态图：`docs/assets-attachment-preview.png`

实现：
`gateway/ChatTranscript.MessageAttachment` · `gateway/LiveSession.loadAttachmentImage` ·
`ui/screens/chat/AttachmentPreview.kt` · `RemoteMessageList.UserAttachmentPanel` ·
`InputBar.PendingAttachmentsRail` · `GatewayViewModel.openPendingAttachmentExternally`

## 之前为什么是一句话

`ChatTranscript` 解析 `user/message` 时只数了 `content` 里 `{type:'image'}` / `{type:'file'}` 的个数，
`UserBubble` 手里只有两个 Int，只能画「N 张图片 / N 个文件」。附件本体（名字、大小、attachmentId）
在事件里一直都有，只是没被解析、也没被渲染。

## 现在读的字段（对齐 DSH `ContentBlock`）

```json
{"type":"image","attachment":{"attachmentId":"…","mediaType":"image/jpeg","bytes":2048,
                              "width":800,"height":600,"name":"a.jpg"}}
{"type":"file","attachment":{"attachmentId":"…","name":"校内奖助学金附件3.docx","bytes":133120}}
```

兼容旧形态：内联 `data`（`data:image/…;base64,…`）、`url/src/path`、只有 `receiptId` 的文件块。

| 字段 | 用途 |
| --- | --- |
| `attachmentId` | 图片缩略图凭它走 `session/attachment` 取字节 |
| `name` | 文件卡标题 / 图片 alt / 预览标题 |
| `bytes` / `width` / `height` | 文件卡副标题、图片缩略图比例 |
| `inlineRef` | 内联图片直接显示，不走 RPC |

## 图片字节从哪来（三级回落）

1. 内联 `data:` → 本地解码；
2. 刚发出的图片：`LiveSession` 按 `name|bytes` 留了本地副本，服务端回灌前后都不会闪白；
3. 落库引用：`session/attachment`（Typert Remote，入参 `{request:{sessionId, attachment:{…}}}`，
   回 `{attachment, data}`，`data` 是 base64），按 `attachmentId` 存进 24 张的 LruCache。

失败就显示相册占位，不让一张图把整条消息拖成空白。

## 气泡里的排版

- 单张图片 200dp 宽，多张 136dp、每行两张（310dp 气泡内宽 282dp）；
- 比例取 `width/height` 并夹在 0.6–1.7，裁切用 `ContentScale.Crop`；
- 文件卡：白底 14dp 圆角、蓝色图标底片（代码文件换 `FILE_CODE`）、文件名两行、副标题 `DOC · 133 KB`；
- 附件区在正文下方，间距 8dp；没有正文时只显示附件。

## 输入栏点击预览

- 图片 chip：点击 → 全屏黑底预览（等比 `Fit`，右上角关闭），仍有右上角 ✕ 移除角标；
- 文件 chip：点击 → 信息卡（文件名、类型 · 大小），带「用其他应用打开」；
- 「用其他应用打开」把暂存字节写进 `cache/preview/<文件名>`，经 `FileProvider` 交给系统 Intent
  （doc/pdf/zip 没有内建渲染器，只能外部打开）；无处理应用时用顶部轻提示兜底；
- 上传失败的文件 chip 点击仍是「重试」，不弹预览。

## 覆盖范围

- DSH 会话（含排队/插话）与 BOT 单聊共用同一套 `user/message` → `UserBubble`；
- BOT 群聊只有文本；服务端回灌的文件块没有本地副本，预览只给信息卡，不假装能打开；
- 乐观气泡在发送瞬间就有附件明细，服务端回灌后按 `rpcId` 折叠成同一条，不会出现两份。

## 测试

`ChatTranscriptTest` 新增两条：durable attachment 引用（名字/大小/attachmentId/宽高）与
内联 `data:` 图片。`./gradlew :app:testDebugUnitTest` 通过；产物 `dist/QuayBot-0.1.9-debug.apk`。