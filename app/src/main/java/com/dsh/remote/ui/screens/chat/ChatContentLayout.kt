package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 顶部雾化（渐变虚化）带的物理高度：原 156dp，按要求改为原本的一半 78dp。
 * 渐变仍是 0 → 透明四档 colorStops，只压缩纵向长度，收得更快、覆盖更短的一段消息。
 */
internal val ChatTopFadeHeightDp: Dp = 78.dp

/**
 * 最早一条消息的物理顶部留白：顶栏与（BOT 模式的）形象预留之外，再留 24dp 阅读间距。
 * 顶部雾化带高 [ChatTopFadeHeightDp]（78dp），最早消息必须能完整落在雾化带下方才不被遮挡。
 *
 * 标准模式（HARNESS）顶部形象模块已移除：只保留顶栏 88dp + 24dp 阅读间距；
 * BOT 模式仍额外预留居中的 bot 形象模块高度，随档位（小/中/大）变化，无档不预留。
 */
internal fun chatContentTopPadding(isBotMode: Boolean, sizeLevel: BotAvatarSizeLevel): Dp =
    88.dp + (if (isBotMode) sizeLevel.moduleReservedHeightDp().dp else 0.dp) + 24.dp

/** 兼容旧调用的纯函数重载：默认小档。 */
internal fun chatContentTopPadding(isBotMode: Boolean): Dp =
    chatContentTopPadding(isBotMode, BotAvatarSizeLevel.SMALL)

/**
 * LazyColumn(reverseLayout = true) 只反转条目顺序，不反转 PaddingValues 的物理边缘。
 * top 始终是最早消息上方的留白，bottom 始终是最新消息下方的留白。
 *
 * 旧代码在这里把 top/bottom 交换了一次，导致「顶部只分到输入栏高度、底部却分到形象预留」，
 * 正是最早消息被雾化遮住 + 最新消息底部留白过多的根因。此函数把它固定为恒等，纯函数便于单测。
 */
internal fun transcriptPhysicalPadding(contentPadding: PaddingValues): PaddingValues = contentPadding

/**
 * 卡片区常驻预留高度（50dp）：无论当前是否有卡片，聊天记录底部都固定留出这块空位。
 * 卡片正好落在这个预留区里——无卡时是空白预留，有卡时卡片填进来，展开时区域可超过它。
 */
internal val DockCardReservedHeightDp: Dp = 38.dp

/**
 * 专用卡片区固定行高（px 由 density 换算）：卡片本身折叠态的高度（≤预留高度）。
 */
internal val DockCardSlotHeightDp: Dp = 44.dp

/**
 * 消息列表底部留白（px）：键盘/导航栏占位 + 输入栏整摞高度 + 输入栏容器底部内边距。
 * 与输入栏自身的上移口径（maxOf(ime, navigationBars)）完全一致 —— 会话因此随输入框同步上移。
 *
 * [inputBarHeightPx]：主输入卡片高度 + 专用卡片区固定槽高（有卡时）。卡片区高度恒定，
 * 所以正文不会被卡片内容的增减顶动；padding 直接跟随，无需「快增慢减」延迟（那会卡半空）。
 * [ignoreIme]：侧边栏激活时主会话页忽略键盘高度，避免侧栏搜索框调起键盘误抬主页面。
 * [barPaddingPx]：输入栏容器底部内边距（16dp），消息必须避开它，不算重复。
 */
internal fun chatBottomContentPaddingPx(
    imeBottomPx: Int,
    navigationBottomPx: Int,
    inputBarHeightPx: Int,
    barPaddingPx: Int,
    ignoreIme: Boolean = false,
): Int {
    val insetPx = if (ignoreIme) navigationBottomPx else maxOf(imeBottomPx, navigationBottomPx)
    return insetPx + inputBarHeightPx + barPaddingPx
}

/**
 * 计算输入栏整摞高度（驱动正文 padding 的口径）。
 *
 * [composerPx]：主输入卡片自身高度（用户主动输入，实时跟随）。
 * [dockAreaPx]：专用卡片区**实际上报高度**——折叠态恒定一行，展开态随内容变高。
 * [reservedPx]：卡片区**常驻预留高度**（50dp）——即使没有卡片，聊天记录底部也固定留这块空位，
 *   取 max(实际上报, 预留) 保证无卡时不塌陷、有卡时至少留出预留位、展开时可继续增长。
 *
 * 纯函数，便于单测锁定「常驻预留 + 展开让位」的契约。
 */
internal fun inputStackHeightPx(
    composerPx: Int,
    dockAreaPx: Int,
    reservedPx: Int,
): Int = composerPx + maxOf(dockAreaPx, reservedPx)

/** 上限裁剪的纯函数（展开区队列/计划条目太多时只保留最新 N 条，防撑高）。 */
internal fun <T> capLatest(items: List<T>, max: Int): List<T> =
    if (items.size <= max) items else items.takeLast(max)
