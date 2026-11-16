package com.dsh.remote.ui.screens.chat

import androidx.compose.ui.graphics.Color

// 复刻屏共用的颜色与假数据，原先都在 ChatReplicaScreen.kt 顶部。
// 对标 remote 的 ui/md/：共用 UI 基础放子包，入口与各组件都从这里取，不再各写一份。
// 浅色模式（豆包 App 浅色风格）：整体背景极浅暖灰白，气泡浅蓝/浅冷灰，文字深灰黑。
internal val BgBlack = Color(0xFFF5F6F7)
internal val BubbleGray = Color(0xFFE9EBEE)
internal val SessionActiveGray = Color(0xFFC9CFD8)
internal val BubbleBlue = Color(0xFFDCEBFE)
internal val TextWhite = Color(0xFF1F2329)
internal val TextGray = Color(0xFF8A8F98)
internal val LinkBlue = Color(0xFF0A7CFF)
internal val SurfaceWhite = Color(0xFFFFFFFF)
internal val BorderLight = Color(0xFFE0E0E0)
internal val PreviewGray = Color(0xFFDDE1E6)

data class ReplicaCard(val title: String, val subtitle: String)

data class ReplicaMessage(val text: String, val isUser: Boolean, val card: ReplicaCard? = null)

internal fun initialMessages() = listOf(
    ReplicaMessage(
        text = "2 台在线，2 台离线。\n\n在线：\n• arm（100.64.0.1）\n• 0cadhjae-vm35px（100.64.0.2）\n\n离线：\n• ace-3-pro（手机，1 小时前离线）\n• win-9fs0t4230l0（55 分钟前离线，重启后还没回来）",
        isUser = false
    ),
    ReplicaMessage(text = "检查住宅 ip 项目现在有美国 ip 了没", isUser = true),
    ReplicaMessage(
        text = "没有，还是日本。\n\n当前出口是 203.0.113.20，东京，KDDI 家宽（DION），11 月 12 日切换后一直没变过。\n\n这个住宅项目只接 VPN Gate 日本节点，池子里全是日本 IP，没有美国的。要美国住宅 IP 得另接美国的源，现有项目本身不带。",
        isUser = false
    ),
    // 富媒体/任务卡片示例：AI 回复里带文档时用浅灰圆角卡片，上为图片预览区，
    // 下为左图标 + 标题 + 副标题 + 右侧三点
    ReplicaMessage(
        text = "",
        isUser = false,
        card = ReplicaCard(title = "职业规划大赛文件.pdf", subtitle = "PDF · 刚刚生成")
    )
)
