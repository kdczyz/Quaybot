package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class DisplayModeOption(
    val id: String,
    val title: String,
    val detail: String,
)

private val displayModeOptions = listOf(
    DisplayModeOption("compact", "简洁", "折叠时只留最新 1 步，其余点开查看"),
    DisplayModeOption("standard", "标准", "折叠时留最新 3 步，保留实时摘要"),
    DisplayModeOption("detailed", "详细", "运行中全部步骤，隐藏思考和详情"),
    DisplayModeOption("hidden", "不展示工具调用", "整组过程不出现，也不留折叠摘要"),
)

/**
 * 工作步骤设置的唯一页面。三个字段各自只负责一件事：
 * transcriptView=折叠态铺几步 / 是否展示工具调用；collapseTiming=流程何时收起；foldedReplies=保留哪些回复。
 */
@Composable
internal fun WorkStepsSettings(
    transcriptView: String,
    collapseTiming: String,
    foldedReplies: String,
    onTranscriptViewChange: (String) -> Unit,
    onCollapseTimingChange: (String) -> Unit,
    onFoldedRepliesChange: (String) -> Unit,
) {
    val normalizedMode = DshChatModel.TranscriptViewMode.normalize(transcriptView)
    val hidesToolCalls = DshChatModel.TranscriptViewMode.hidesToolCalls(normalizedMode)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsCard(title = "工作步骤显示") {
            Text(
                "折叠时只铺最新几步，点开标题看全部；最后一档完全不出现工具调用。",
                color = TextGray,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 12.dp),
            ) {
                displayModeOptions.chunked(2).forEach { rowOptions ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowOptions.forEach { option ->
                            ChoiceCard(
                                title = option.title,
                                detail = option.detail,
                                selected = normalizedMode == option.id,
                                modifier = Modifier.weight(1f),
                                onClick = { onTranscriptViewChange(option.id) },
                            )
                        }
                    }
                }
            }
        }

        SettingsCard(title = "会话流程收起") {
            Text(
                "已完成的工具调用流程何时收成一行摘要；回答仍在生成时始终展示实时进度。",
                color = TextGray,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.padding(top = 14.dp),
            ) {
                ChoicePair(
                    title = "收起时机",
                    firstId = "completion",
                    firstTitle = "回答结束后",
                    secondId = "next-input",
                    secondTitle = "下次有新消息时",
                    selectedId = collapseTiming,
                    enabled = !hidesToolCalls,
                    disabledHint = "这一档不展示工具调用，没有流程可收起",
                    onSelect = onCollapseTimingChange,
                )
                ChoicePair(
                    title = "收起后保留的回复",
                    subtitle = "只保留最终回答；本轮全部工具记录合并收成一条",
                    firstId = "all",
                    firstTitle = "全部回复",
                    secondId = "final",
                    secondTitle = "仅最终回答",
                    selectedId = foldedReplies,
                    onSelect = onFoldedRepliesChange,
                )
            }
        }
    }
}

@Composable
private fun ChoicePair(
    title: String,
    firstId: String,
    firstTitle: String,
    secondId: String,
    secondTitle: String,
    selectedId: String,
    onSelect: (String) -> Unit,
    subtitle: String = "",
    enabled: Boolean = true,
    disabledHint: String = "",
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f)) {
        Text(title, color = TextWhite, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        val hint = if (enabled) subtitle else disabledHint.ifBlank { subtitle }
        if (hint.isNotBlank()) {
            Text(
                hint,
                color = TextGray,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 8.dp),
        ) {
            ChoiceCard(
                title = firstTitle,
                selected = selectedId == firstId,
                enabled = enabled,
                modifier = Modifier.weight(1f),
                onClick = { onSelect(firstId) },
            )
            ChoiceCard(
                title = secondTitle,
                selected = selectedId == secondId,
                enabled = enabled,
                modifier = Modifier.weight(1f),
                onClick = { onSelect(secondId) },
            )
        }
    }
}

@Composable
private fun ChoiceCard(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String = "",
    enabled: Boolean = true,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) LinkBlue.copy(alpha = 0.14f) else ChipBg,
        border = BorderStroke(1.dp, if (selected) LinkBlue else BorderLight),
        modifier = modifier
            .heightIn(min = if (detail.isEmpty()) 52.dp else 82.dp)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            ),
    ) {
        Column(
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (detail.isEmpty()) 52.dp else 82.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                title,
                color = if (selected) LinkBlue else TextWhite,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            )
            if (detail.isNotEmpty()) {
                Text(
                    detail,
                    color = TextGray,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}
