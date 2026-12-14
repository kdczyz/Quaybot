# QuayBot 官网 ToDo

## 产品叙事与视觉
- [x] 交付高级质感的 QuayBot 官方产品官网首页，包含清晰产品定位、核心价值、主要 CTA 与 Android 下载引导。
- [x] 使用单一主 CTA，围绕远程管理 AI Agent 工作站与服务器的开发者和研究者展开叙事。
- [x] 保留 QuayBot 原生 Android 产品的真实品牌语气与界面气质，不虚构价格、用户数、客户 logo 或未经项目资料支持的事实。

## 核心能力展示
- [x] 展示 SSH 零暴露隧道与 Remote Gateway 双连接方式，突出无需暴露公网端口和安全接入。
- [x] 展示实时 Agent 会话，包括流式回复、Thinking Effort、工具调用轨迹、代码 Diff、插话与排队输入。
- [x] 展示多 BOT 团队协作，包括角色指令、群聊协同、模型绑定和插件接入。
- [x] 展示远端虚拟屏与宿主机实时监控，包括屏幕预览、触控操作、CPU、内存、磁盘和 Token 指标。
- [x] 展示产物收发与离线内容能力，包括 Markdown、代码、图片预览、下载进度、ZIP 导出、Mermaid 和 KaTeX。
- [x] 展示原生动态 Bot 形象，包括状态、程序化表情、黏土色板和可定制画廊。

## 实机演示与下载
- [x] 建立基于现有 Android UI 截图和 HTML 预览的实机演示区域。
- [x] 提供可点击的演示切换，不把浏览器展示层误称为 Android Compose 源码运行。
- [x] 提供 Android 8.0 以上支持、快速连接流程、GitHub 文档与 APK 下载引导。

## 安全与交付
- [x] 展示 Android Keystore、AES256 GCM、SSH 主机密钥 TOFU、凭据不落盘和离线渲染策略。
- [x] 完成语义化 HTML、无障碍焦点、移动端 390px 检查、页面元信息、favicon 与 routes 清单。
- [x] 使用托管 Web 预览验证首页返回正常 HTML，再保存 Manus checkpoint；不修改 Android 原生源码。

## 验证记录
- [x] 首页、routes、图像素材、三个原始 HTML 演示文件与 404 页面已通过 HTTP 200 验证。
- [x] `node --check app.js` 已通过。
- [x] `manus-webdev.json` 已保留项目 ID，并补充官网用途说明。
- [x] 品牌图标已上传至 Manus Webdev 公共存储：`/manus-storage/public/logo_4819ac53.png`。
