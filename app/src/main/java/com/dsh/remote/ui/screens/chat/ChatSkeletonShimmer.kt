package com.dsh.remote.ui.screens.chat

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 「加载中」的骨架屏：灰块按真内容摆位，**每个占位块各自扫一条光**。
 *
 * 关键取舍：光不是一条贯穿整屏的光带（那会像一条扫描线压在所有内容上），而是把这条光
 * 按占位块切开 —— 每个块只在自己的矩形里从左扫到右，块与块之间互不越界。视觉上就是
 * 「一堆小流光在各自的占位块里闪」，块有多少就有多少道光，但相位同一，读起来仍然是
 * 一次整体的加载提示。
 *
 * 性能三条：
 * 1. 只用一个 `rememberInfiniteTransition`（1500ms 匀速、循环），所有块共用同一个进度值；
 * 2. 进度只在 `drawWithContent` 的绘制阶段读（组合期不读），逐帧不重组、不重新 measure；
 * 3. 每块只画一个渐变矩形（没有额外图层、没有 blur、没有 clipPath 重算），位移交给 GPU。
 */
internal const val SkeletonSweepMillis = 1500

/**
 * 每块里那条小光的宽度占该块宽度的比例。0.5 是实测手感：
 * 再宽（0.9）整块几乎同时发亮，看起来像「一块整体闪了一下」而不是「一条光扫过去」；
 * 再窄（0.25）在 11dp 的细条上根本看不出运动。
 */
internal const val BlockBeamFraction = 0.5f

/** 行间距，与真实会话里「助手回复 / 用户气泡」之间的呼吸感一致。 */
private val SkeletonRowGap = 20.dp

/**
 * 五种骨架行的实测高度（dp），必须和下面各 Block 的实际排版保持一致：
 * 增删一行里的内容时同步改这里，否则铺满算出来的行数会不准。
 * 顺序即循环顺序：助手长回复 → 用户气泡 → 助手短回复 → 工具卡 → 用户单行。
 */
private val SkeletonRowHeights = listOf(72f, 52f, 30f, 67f, 33f)

/**
 * 按可用高度算出要铺哪些行（值为行类型 0..4）：本行的块高放得下就继续加，放不下才停。
 * 纯函数、不做测量、不读组合期状态。
 */
internal fun skeletonRowSlotsFor(available: Dp): List<Int> {
    val cap = available.value
    if (cap <= 0f) return listOf(0, 1)
    val out = ArrayList<Int>(12)
    var used = 16f // 上下内边距
    while (out.size < 12) {
        val type = out.size % SkeletonRowHeights.size
        if (used + SkeletonRowHeights[type] > cap) break
        out.add(type)
        used += SkeletonRowHeights[type] + SkeletonRowGap.value
    }
    // 底部还剩得出空档：补一条放得下的最高款收尾，避免最后一截白底露出来。
    if (out.size < 12) {
        val remaining = cap - used
        SkeletonRowHeights.indices
            .filter { SkeletonRowHeights[it] <= remaining }
            .maxByOrNull { SkeletonRowHeights[it] }
            ?.let { out.add(it) }
    }
    if (out.isEmpty()) return listOf(0, 1)
    return out
}

/**
 * 某一块里小光的起始 x（该块自身坐标系）：起点整条光在块左外侧，终点整条光出块右边，
 * 行程 = 块宽 + 光带宽，一个周期通扫一次，匀速、无空等。纯函数，便于单测。
 */
internal fun shimmerBandStart(progress: Float, blockWidthPx: Float, bandFraction: Float = BlockBeamFraction): Float {
    if (blockWidthPx <= 0f) return 0f
    val band = blockWidthPx * bandFraction
    return -band + (blockWidthPx + band) * progress.coerceIn(0f, 1f)
}

/** 骨架配色：深浅主题各一套，块分三档灰度才有「按内容分层」的骨架感。 */
private data class SkeletonPalette(
    val solid: Color,
    val soft: Color,
    val user: Color,
    val beamTint: Color,
    val beamAlpha: Float,
)

@Composable
private fun skeletonPalette(): SkeletonPalette {
    val light = DshTheme.isLight
    return SkeletonPalette(
        solid = if (light) Color(0xFFDCE0E8) else Color(0xFF2A2E38),
        soft = if (light) Color(0xFFE7EAF0) else Color(0xFF23262E),
        user = if (light) Color(0xFFD7E0ED) else Color(0xFF242C3A),
        // 浅色底上的光必须够白才看得见；深色底上只要薄薄一层提亮。
        beamTint = Color.White,
        beamAlpha = if (light) 0.62f else 0.16f,
    )
}


/**
 * 防闪：加载只要持续超过 140ms 才铺骨架。
 * 会话有本地缓存时切换是「瞬间完成」，直接铺骨架会闪一下白块；延迟一档就只把真正在等的
 * 那段时间盖成骨架，快到看不见的加载保持原样。
 */
@Composable
internal fun rememberSkeletonGate(loading: Boolean, delayMs: Long = 140L): Boolean {
    var shown by remember(loading) { mutableStateOf(false) }
    LaunchedEffect(loading) {
        if (loading) {
            kotlinx.coroutines.delay(delayMs)
            shown = true
        } else {
            shown = false
        }
    }
    return shown
}

/** 所有骨架共用的一台动画时钟：1500ms 匀速，循环不止。 */
@Composable
private fun rememberSkeletonProgress(): State<Float> {
    val transition = rememberInfiniteTransition(label = "skeleton-sweep")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = SkeletonSweepMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "skeleton-sweep-x",
    )
}

/**
 * 给一块占位块盖上它自己的小光：绘制阶段读进度，只在本块矩形内平移，块外绝不越界。
 * 必须放在 `.clip(形状)` 之后，光会被同一个形状裁住（圆头像就是圆形光斑、气泡就是气泡内的光）。
 */
private fun Modifier.blockShimmer(
    progress: State<Float>,
    tint: Color,
    alpha: Float,
): Modifier = drawWithContent {
    drawContent()
    val w = size.width
    if (w <= 0f || alpha <= 0f) return@drawWithContent
    val band = w * BlockBeamFraction
    val start = shimmerBandStart(progress.value, w)
    drawRect(
        brush = Brush.horizontalGradient(
            colorStops = arrayOf(
                0f to tint.copy(alpha = 0f),
                0.38f to tint.copy(alpha = alpha * 0.42f),
                0.5f to tint.copy(alpha = alpha),
                0.62f to tint.copy(alpha = alpha * 0.42f),
                1f to tint.copy(alpha = 0f),
            ),
            startX = start,
            endX = start + band,
        ),
        size = size,
    )
}

// ── 会话区骨架 ─────────────────────────────────────────────────────

/**
 * 会话区（消息列表）骨架：按真实消息的排版铺灰块 —— 助手回复（左侧小头像 + 多行正文 +
 * 折叠工具行）、右侧用户气泡、工具卡，每个块各自扫光。
 */
@Composable
internal fun ChatLoadingSkeleton(
    modifier: Modifier = Modifier,
) {
    val palette = skeletonPalette()
    val progress = rememberSkeletonProgress()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds(),
    ) {
        val rowSlots = skeletonRowSlotsFor(maxHeight)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp)
                .padding(top = 10.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(SkeletonRowGap),
        ) {
            rowSlots.forEach { slot ->
                when (slot) {
                    0 -> AssistantSkeletonRow(palette, progress, lines = 3, withToolLine = true)
                    1 -> UserSkeletonBubble(palette, progress, fractions = listOf(1f, 0.62f))
                    2 -> AssistantSkeletonRow(palette, progress, lines = 2, withToolLine = false)
                    3 -> ToolCardSkeletonRow(palette, progress)
                    else -> UserSkeletonBubble(palette, progress, fractions = listOf(0.86f))
                }
            }
        }

        // 底部软化：末行可能被容器切掉，用底色渐隐收口，避免硬切口。
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(64.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(BgBlack.copy(alpha = 0f), BgBlack, BgBlack),
                    )
                ),
        )
    }
}

@Composable
private fun AssistantSkeletonRow(
    palette: SkeletonPalette,
    progress: State<Float>,
    lines: Int,
    withToolLine: Boolean,
) {
    // 不摆左侧头像：骨架只表达「这里将出现一段正文」，头像属于会话外壳（顶栏/形象），
    // 摆在每行前面反而会抢视线、也容易在窄屏上被左边缘切掉半个圆。
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        assistantLineFractions(lines).forEach { fraction ->
            SkeletonBar(fraction, 11.dp, palette.solid, progress, palette)
        }
        if (withToolLine) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.padding(start = 2.dp, top = 2.dp),
            ) {
                Box(
                    Modifier
                        .size(12.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(palette.soft)
                        .blockShimmer(progress, palette.beamTint, palette.beamAlpha),
                )
                SkeletonBar(0.38f, 9.dp, palette.soft, progress, palette)
            }
        }
    }
}

@Composable
private fun UserSkeletonBubble(
    palette: SkeletonPalette,
    progress: State<Float>,
    fractions: List<Float>,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.66f)
                .clip(RoundedCornerShape(14.dp))
                .background(palette.user)
                // 气泡整体算一块：一条光扫过整个气泡，里面的文字条不再各扫一次。
                .blockShimmer(progress, palette.beamTint, palette.beamAlpha)
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            fractions.forEach { fraction ->
                Box(
                    Modifier
                        .fillMaxWidth(fraction.coerceIn(0.05f, 1f))
                        .height(11.dp)
                        .clip(RoundedCornerShape(5.5.dp))
                        .background(palette.user.copy(alpha = 0.55f)),
                )
            }
        }
    }
}

@Composable
private fun ToolCardSkeletonRow(
    palette: SkeletonPalette,
    progress: State<Float>,
) {
    // 工具卡也占满整行、不再留左侧头像位：光只扫这一张卡，卡内行保持静态灰。
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.soft)
            .blockShimmer(progress, palette.beamTint, palette.beamAlpha)
            .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                Modifier
                    .size(13.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(palette.solid),
            )
            SkeletonStaticBar(0.34f, 10.dp, palette.solid)
            Spacer(Modifier.width(2.dp))
            SkeletonStaticBar(0.16f, 8.dp, palette.solid.copy(alpha = 0.6f))
        }
        SkeletonStaticBar(0.88f, 9.dp, palette.solid.copy(alpha = 0.7f))
        SkeletonStaticBar(0.58f, 9.dp, palette.solid.copy(alpha = 0.7f))
    }
}

/** 一条会自己扫光的占位条（独立块）。 */
@Composable
private fun SkeletonBar(
    fraction: Float,
    height: Dp,
    color: Color,
    progress: State<Float>,
    palette: SkeletonPalette,
) {
    Box(
        Modifier
            .fillMaxWidth(fraction.coerceIn(0.05f, 1f))
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(color)
            .blockShimmer(progress, palette.beamTint, palette.beamAlpha),
    )
}

/** 权重占位的条（侧栏行用）：宽度按父容器的权重分配，不和固定宽块抢测量。 */
@Composable
private fun RowScope.SkeletonWeightedBar(
    fraction: Float,
    height: Dp,
    color: Color,
    progress: State<Float>,
    palette: SkeletonPalette,
) {
    Box(
        Modifier
            .weight(fraction.coerceIn(0.05f, 0.95f))
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(color)
            .blockShimmer(progress, palette.beamTint, palette.beamAlpha),
    )
}

/** 卡内的次级条：不加光，跟着外层整卡那一次扫光走。 */
@Composable
private fun SkeletonStaticBar(
    fraction: Float,
    height: Dp,
    color: Color,
) {
    Box(
        Modifier
            .fillMaxWidth(fraction.coerceIn(0.05f, 1f))
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(color),
    )
}

/** 助手回复的行宽序列：首行接近满宽、往下逐渐收短，读起来就像一段真在加载的文字。 */
private fun assistantLineFractions(lines: Int): List<Float> = when (lines.coerceAtLeast(1)) {
    1 -> listOf(0.84f)
    2 -> listOf(0.97f, 0.58f)
    3 -> listOf(0.97f, 0.85f, 0.46f)
    else -> listOf(0.97f, 0.88f, 0.9f, 0.4f)
}

// ── 侧边栏骨架 ─────────────────────────────────────────────────────

/**
 * 左侧栏骨架：形状照抄真实列表 —— 文件夹头（小方块图标 + 名称条 + 右侧计数条）下面是
 * 若干条会话行（标题条 + 右端时间条）。每行、每条都是独立占位块，各自扫自己的光。
 *
 * 用在三种刷新时刻：进 BOT 模式拉 BOT 列表、BOT → 标准切回来重拉会话、主机刚连上会话列表还没回来。
 */
@Composable
internal fun SidebarSkeletonRows(
    modifier: Modifier = Modifier,
    rowCount: Int = 7,
    showFolderHeader: Boolean = true,
) {
    val palette = skeletonPalette()
    val progress = rememberSkeletonProgress()
    val titleFractions = listOf(0.62f, 0.48f, 0.72f, 0.56f, 0.80f, 0.44f, 0.66f, 0.52f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (showFolderHeader) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            ) {
                Box(
                    Modifier
                        .size(15.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(palette.solid)
                        .blockShimmer(progress, palette.beamTint, palette.beamAlpha),
                )
                SkeletonWeightedBar(0.34f, 11.dp, palette.solid, progress, palette)
                Spacer(Modifier.weight(0.5f))
                Box(
                    Modifier
                        .width(20.dp)
                        .height(9.dp)
                        .clip(RoundedCornerShape(4.5.dp))
                        .background(palette.soft)
                        .blockShimmer(progress, palette.beamTint, palette.beamAlpha),
                )
            }
        }
        for (i in 0 until rowCount) {
            val fraction = titleFractions[i % titleFractions.size]
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp),
            ) {
                // 权重分配：固定宽度的「时间条」先被扣掉，剩下的宽度按比例分给标题条与留白，
                // 避免用 fillMaxWidth(比例) 在窄屏上和固定宽块抢空间导致挤压。
                SkeletonWeightedBar(
                    fraction = fraction,
                    height = 11.dp,
                    color = if (i == 0) palette.solid else palette.soft,
                    progress = progress,
                    palette = palette,
                )
                Spacer(Modifier.weight(1f - fraction))
                Box(
                    Modifier
                        .width(30.dp)
                        .height(9.dp)
                        .clip(RoundedCornerShape(4.5.dp))
                        .background(palette.soft)
                        .blockShimmer(progress, palette.beamTint, palette.beamAlpha),
                )
            }
        }
    }
}
