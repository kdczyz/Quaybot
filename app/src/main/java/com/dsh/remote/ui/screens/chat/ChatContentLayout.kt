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
 * BOT 模式仍额外预留居中的 bot 形象模块高度 [BotAvatarModuleReservedHeight]。
 */
internal fun chatContentTopPadding(isBotMode: Boolean): Dp =
    88.dp + (if (isBotMode) BotAvatarModuleReservedHeight else 0.dp) + 24.dp

/**
 * LazyColumn(reverseLayout = true) 只反转条目顺序，不反转 PaddingValues 的物理边缘。
 * top 始终是最早消息上方的留白，bottom 始终是最新消息下方的留白。
 *
 * 旧代码在这里把 top/bottom 交换了一次，导致「顶部只分到输入栏高度、底部却分到形象预留」，
 * 正是最早消息被雾化遮住 + 最新消息底部留白过多的根因。此函数把它固定为恒等，纯函数便于单测。
 */
internal fun transcriptPhysicalPadding(contentPadding: PaddingValues): PaddingValues = contentPadding

/**
 * 消息列表底部留白（px）：键盘/导航栏占位 + 输入栏整摞高度 + 输入栏容器底部内边距。
 * 与输入栏自身的上移口径（maxOf(ime, navigationBars)）完全一致 —— 会话因此随输入框同步上移。
 *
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
