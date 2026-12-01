# 产物交付卡片：下载 / 打开 / 折叠与输入栏遮罩

本轮把「产物下载后」这条链收敛成一条：**下载 → 百分比 → 打开（交给手机上合适的 app）**，
并把输入栏遮罩的上边界改成实测定位。

![输入栏遮罩边界](assets-input-mask-edge.png)

## 1. 输入栏遮罩：从卡片上沿开始，不再从卡片中间

- 文件：`app/src/main/java/com/dsh/remote/ui/screens/ChatReplicaScreen.kt`（遮罩 `drawBehind`）、
  `app/src/main/java/com/dsh/remote/ui/screens/chat/InputBar.kt`（新增 `onComposerTopChanged`）。
- 旧口径：`veilTop = 屏幕高 - 底部 inset - 16dp - 卡片高` 推算出「卡片中线」，
  再在中线以上铺 44dp 渐隐带。实机上两个后果：实色从**卡片垂直中线**开始（卡片上半截里的字还露着），
  中线以上一层白雾把正文、状态行和进度行都压灰。
- 新口径：输入卡片用 `onGloballyPositioned` 上报**实测窗口上沿**，遮罩严格从这条线拉起；
  44dp 渐隐带删除（`ChatComposerVeilFadeDp` 一并移除）。推算公式只在卡片尚未上屏的头几帧兜底。
- 顶部 156dp 渐隐带（`Brush.verticalGradient`）保持不变。

## 2. 移除「在主机打开」，只保留下载

- 交付卡片行：删除 `hostDesktop?.available` 分支的「在主机打开」按钮，未下载时保留「预览」。
- 预览抽屉：删除「主机打开」入口，保留「下载到本地 / 打开文件 / 复制路径」。
- 连带清掉 `TurnDeliverablesTail` 的 `hostDesktop`、`onOpenPresentedOnHost` 参数与
  `PresentedFilesList` 的同名参数；`RemoteMessageList` 不再收集 `hostDesktopFlow`。

## 3. 下载时显示百分比

- 卡片右侧胶囊在下载中直接显示百分比（`42%`），下方细进度条同步；副标题显示 `42% · 1.2 MB / 3.4 MB`。
- 网关流式下载本来就有 `Content-Length` 进度；本次补上 **DSH 直连回落通道**：
  `DshRpc.callBinary` 新增 `onProgress`，按响应体 `Content-Length` 边读边报，
  `LiveSession.downloadDeliverableBytes(path, onProgress)` 透传，`downloadDeliverableViaGateway`
  的兜底路径不再只发一次 `(0,0)`（以前只能显示「下载中…」到底）。

## 4. 下载完成后「打开」交给系统挑 app

`LocalDownloadStore.open()` 重写为三轮降级，任一轮成功即止：

1. **原 URI**（自家 FileProvider / MediaStore 下载项）→ `ACTION_VIEW` 精确 MIME，
   失败再试通配 MIME，让系统把所有能看文件的 app 列出来给用户挑；
2. **私有副本**：`cacheDir/open/<name>` + FileProvider URI。SAF 文档 URI
   （自定义下载目录写出来的 `…documents/tree/…`）第三方查看器读不出内容，
   表现就是「点了没反应」，这类 URI 直接跳过第一轮；
3. **分享面板**兜底；全都不成时抛出可读原因（Toast 可见，不再静默）。

其它两处修正：

- MIME 按扩展名补齐（`.md/.kt/.py/.ts/.zip/.apk` 等 MimeTypeMap 给不出类型的），
  否则 `octet-stream` 匹配不到任何 app；
- `openDownloadedFile` 的两条静默 `return` 改成可见提示（「找不到下载记录」/「下载失败了」）。

## 5. 本轮已编辑文件默认不展开

- `ChangedFilesCard`：只要有 **≥2 个文件**就默认**一行都不铺**，只留标题行
  （「已编辑 N 个文件 +x -y」）与「全部 N 个文件」开关；展开后一次性列全，再点「收起」。
  单文件仍直接显示那一条（没有折叠意义）。
- 旧阈值 `>4` 会让 2–4 个文件的改动卡默认全摊开，与「默认折叠」诉求不符，已下调到 `>1`。

## 6. 产物卡只显示最新一轮

- 旧行为：交付卡与引用图按 `deliverablesByTurn` 挂在**每一轮**最终回答后；用户继续提问开启新一轮后，
  上一轮的产物卡就留在会话中间，看起来「夹在消息之间」。
- 新行为（`RemoteMessageList`）：只有 `entryTurn == latestTurn` 时渲染该轮的交付卡与引用图，
  旧轮次一律不铺，产物始终出现在最新一轮回答下方。
- 挂载点由 `DshChatModel.deliverablesAnchorByTurn`（纯函数）给出：展示序（新→旧）里该轮
  **第一次出现**的下标 = 最终回答（视觉最底部），卡片挂在它之后落到回答下方，而不是过程步骤之间。

## 7. 回复正文蓝色文件链接

- `[下载 APK](/absolute/path/app.apk)`、`[查看文档](relative/file.md)`、`file://` 与
  `dsh-resource://file/...` 均带可点击注解，不再只是蓝色下划线。
- 自定义引用不再生成 `LinkAnnotation` 覆盖层，而是由 `ClickableText` 直接接收真实触摸；
  标题、段落、列表、表格、引用和折叠块共用这条点击链。新增 Compose 实际触摸测试，
  分别验证文件引用和 HTTP(S) 引用，而非只检查注解存在。
- 点击网页链接交给系统浏览器；点击宿主机文件进入与交付卡相同的预览抽屉，可在线预览或
  「下载到本地」。已下载文件再次点击正文链接会直接调起系统打开方式。
- 文件下载复用 `workspaceFiles/readBytes`、BOT 产物通道、SSH 兜底、MediaStore/SAF 落盘、
  进度通知与持久化下载记录，不建立第二套下载协议。
- Markdown 目标支持 `<带空格路径>`、URL 编码、中文和平衡括号，例如
  `[下载](</home/ubuntu/dist/QuayBot(1) final.apk>)`。

### 远程端口

所有文件流量复用当前 DSH Web 网关的同一个端口及已登录会话。当前主机为
`http://10.0.0.140:3080`，无需额外开放下载端口。SSH 模式下若上游尚未运行，
`RemoteDshBootstrap` 会以 `dsh web --host 127.0.0.1 --port 0 --no-open` 启动专用实例，
由系统分配端口后再经 SSH 回环转发；公网远程接入继续沿用参考项目的 `dsh-remote` 隧道模式。