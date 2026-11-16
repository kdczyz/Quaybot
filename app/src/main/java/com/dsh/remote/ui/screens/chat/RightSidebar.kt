package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// 右侧边栏：轨迹时间线面板，原 ChatReplicaScreen.kt 里主页面下层的 Column 原样抽出。
// 内容来自用户 2026-11-16 03:05 截图：功能完善 (1) 的轨迹。
// 不要背板：整块底板去掉，背景透明，筛选行、搜索、时间线每一项、状态行各自浮空展示。
// 入口从 BoxWithConstraints 里传进带 align(Alignment.CenterEnd) 的 modifier。
// 轨迹从 traceItems 参数来：入口把 LiveSession 映射成的 List<TraceItem> 传进来，
// 只显示实机会话的真实轨迹；无会话时显示空态，不用假数据。
@Composable
internal fun ReplicaRightSidebar(
    modifier: Modifier = Modifier,
    traceItems: List<TraceItem> = emptyList(),
    turns: Int = 0,
    steps: Int = 0,
    speedText: String? = null,
    cacheHitText: String? = null,
    totalText: String? = null
) {
    Column(
        modifier = modifier
            .fillMaxWidth(0.82f)
            .fillMaxHeight()
            .background(Color.Transparent)
            // 顶栏留白由入口传进来的 statusBarsPadding() 负责，这里只留 8dp
            .padding(start = 20.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("时长", color = TextGray, fontSize = 13.sp)
            Spacer(modifier = Modifier.width(8.dp))
            Text("日轮次", color = TextGray, fontSize = 13.sp)
            Spacer(modifier = Modifier.width(8.dp))
            Text("日调用", color = TextGray, fontSize = 13.sp)
            Spacer(modifier = Modifier.width(8.dp))
            Text("日子调用", color = TextGray, fontSize = 13.sp)
            Spacer(modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(SurfaceWhite)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) { Text("搜索", color = TextGray, fontSize = 13.sp) }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("输入", color = TextGray, fontSize = 12.sp)
            Spacer(modifier = Modifier.width(8.dp))
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF4CAF50)))
            Spacer(modifier = Modifier.width(16.dp))
            Text("模型", color = TextGray, fontSize = 12.sp)
            Spacer(modifier = Modifier.width(8.dp))
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF9C7BFF)))
            Spacer(modifier = Modifier.width(16.dp))
            Text("工具", color = TextGray, fontSize = 12.sp)
            Spacer(modifier = Modifier.width(8.dp))
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Color(0xFFFFA726)))
        }
        Spacer(modifier = Modifier.height(12.dp))
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (traceItems.isEmpty()) {
                item {
                    Text("暂无轨迹", color = TextGray, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                }
            }
            items(traceItems) { item ->
                // 每一项各自浮空：单独胶囊底，不靠整块背板
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SurfaceWhite)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Box(
                        modifier = Modifier.size(10.dp).clip(CircleShape).background(
                            when (item.type) {
                                TraceType.TOOL -> Color(0xFFFFA726)
                                TraceType.TIME -> Color(0xFF4CAF50)
                                TraceType.MODEL -> Color(0xFF9C7BFF)
                            }
                        )
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(item.text, color = TextWhite, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2)
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        // 真实数据（DSH session/projections 投影）：轮次/步数取 sessionStats，
        // 速度 = decodeTokens/(decodeMs/1000)，缓存命中 = cacheRead/计费输入，
        // 总 token = 计费输入 + 输出；取不到时只显示轮次/步数，不编数字
        Text(
            buildString {
                append("$turns 轮 $steps 步")
                if (speedText != null) append(" · $speedText")
            },
            color = TextGray, fontSize = 12.sp
        )
        val line2 = listOfNotNull(totalText, cacheHitText).joinToString(" · ")
        if (line2.isNotEmpty()) {
            Text(line2, color = TextGray, fontSize = 12.sp)
        }
    }
}

// 底部状态行已接真实数据：轮次取当前会话 SessionSummary.turns，
// 步数取 LiveSession.itemsFlow.size；token 速度/缓存命中率网关不暴露，已去掉。
