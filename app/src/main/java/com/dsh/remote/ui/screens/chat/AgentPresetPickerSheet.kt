package com.dsh.remote.ui.screens.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dsh.remote.gateway.LiveSession
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 工作模式（Agent 预设）选择器 —— 底部抽屉。
 *
 * 数据源只有一个：网关 `agentPresets/list` 的真值（由 ViewModel 常驻同步）。
 * 抽屉只负责展示与回传 id，不做本地推断；`broken` 的预设可见但不可点，
 * 选中项以网关 `isDefault` / 当前会话预设为准。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentPresetPickerSheet(
    presets: List<LiveSession.AgentPresetItem>,
    activePresetId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit = {},
    syncing: Boolean = false,
    syncedAtMillis: Long? = null,
    syncError: String? = null,
    switchingId: String? = null,
    title: String = "切换工作模式（Agent 预设）",
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SurfaceWhite,
        contentColor = TextWhite,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 38.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFC9CFD8)),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = title,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextWhite,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = presetSyncLine(syncing, syncedAtMillis, syncError, presets.size),
                        fontSize = 11.sp,
                        color = if (syncError != null) Color(0xFFEF4444) else TextGray,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (syncing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 1.6.dp,
                        color = LinkBlue,
                    )
                    Spacer(Modifier.width(6.dp))
                }
                IconButton(onClick = onRefresh, enabled = !syncing) {
                    Icon(
                        Icons.Filled.Refresh,
                        contentDescription = "从网关刷新预设",
                        tint = if (syncing) TextGray else LinkBlue,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            if (presets.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = ChipBg,
                    border = BorderStroke(1.dp, BorderLight.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (syncing) "正在从网关读取预设…" else "网关没有返回任何 Agent 预设，请检查 DSH 预设注册表。",
                        fontSize = 12.5.sp,
                        color = TextGray,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 16.dp),
                    )
                }
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    presets.forEach { preset ->
                        PresetSheetRow(
                            preset = preset,
                            selected = preset.id == activePresetId,
                            switching = switchingId == preset.id,
                            onClick = { onSelect(preset.id) },
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("关闭", color = LinkBlue) }
            }
        }
    }
}

@Composable
internal fun PresetSheetRow(
    preset: LiveSession.AgentPresetItem,
    selected: Boolean,
    switching: Boolean,
    onClick: () -> Unit,
) {
    val broken = preset.broken.isNotBlank()
    val enabled = !broken && !switching
    val label = presetDisplayName(preset, preset.id)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) LinkBlue.copy(alpha = 0.14f) else ChipBg,
        border = BorderStroke(
            1.dp,
            if (selected) LinkBlue.copy(alpha = 0.65f) else BorderLight.copy(alpha = 0.6f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = label,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (broken) TextGray else TextWhite,
                    )
                    if (!preset.builtIn) {
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = LinkBlue.copy(alpha = 0.14f),
                        ) {
                            Text(
                                text = "自定义",
                                fontSize = 10.sp,
                                color = LinkBlue,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                    if (preset.isDefault && !selected) {
                        Spacer(Modifier.width(6.dp))
                        Text("新任务默认", fontSize = 10.sp, color = TextGray)
                    }
                }
                val description = presetDescription(preset)
                if (description.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = description,
                        fontSize = 11.5.sp,
                        color = TextGray,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (broken) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "不可用：${preset.broken}",
                        fontSize = 11.sp,
                        color = Color(0xFFEF4444),
                    )
                }
            }
            when {
                switching -> CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 1.6.dp,
                    color = LinkBlue,
                )
                selected -> Icon(
                    Icons.Filled.Check,
                    contentDescription = "当前模式",
                    tint = LinkBlue,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}

/** 抽屉头部的同步状态：用户要能看出这份列表是不是网关的实时真值。 */
internal fun presetSyncLine(
    syncing: Boolean,
    syncedAtMillis: Long?,
    syncError: String?,
    count: Int,
): String = when {
    syncError != null -> "同步失败：$syncError"
    syncing && syncedAtMillis == null -> "正在从网关同步预设…"
    syncing -> "正在同步网关预设…"
    syncedAtMillis != null -> "已同步网关 · ${presetClock(syncedAtMillis)} · 共 $count 个模式"
    else -> "网关预设 · 共 $count 个模式"
}

internal fun presetClock(millis: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(millis))

/**
 * 预设显示名。
 *
 * 内置预设固定中文显示名 —— 网关对内置项经常直接把 id 回填进 `name`（`standard`/`ptc`/…），
 * 若让 `name` 优先，界面上就会出现裸 id（胶囊变成「stand…」）。自定义预设才用网关 `name`，
 * 且 `name` 与 id 相同（未起中文名）时仍退回 id，不伪造名字。
 */
internal fun presetDisplayName(preset: LiveSession.AgentPresetItem?, fallbackId: String): String {
    val id = preset?.id ?: fallbackId
    when (id) {
        "standard" -> return "标准模式"
        "ptc" -> return "PTC 模式"
        "minimal" -> return "极简模式"
        "cordis" -> return "创造模式"
    }
    val gatewayName = preset?.name?.trim().orEmpty()
    return gatewayName.takeIf { it.isNotBlank() && it != id } ?: id.ifBlank { "标准模式" }
}

/** 预设一句话说明：网关没给中文描述时，内置模式补一句，避免列表里出现空白行。 */
internal fun presetDescription(preset: LiveSession.AgentPresetItem): String {
    val gateway = preset.description.trim()
    if (gateway.isNotBlank() && gateway != preset.id) return gateway
    return when (preset.id) {
        "standard" -> "处理代码、文件和资料，适合大多数任务"
        "ptc" -> "批量调用工具，并对结果筛选、整理、去重、统计"
        "minimal" -> "仅终端与图片读取，适合测试与对比基础表现"
        "cordis" -> "用对话定制 DSH，让智能体编写插件扩展能力"
        else -> ""
    }
}

/** 顶栏胶囊用的短名（「标准模式」→「标准」）。 */
internal fun presetShortLabel(preset: LiveSession.AgentPresetItem?, fallbackId: String): String {
    val full = presetDisplayName(preset, fallbackId)
    return full.removeSuffix("模式").trim().ifBlank { full }
}

/**
 * 网关尚未连上（列表为空）时的占位：只用来让顶栏胶囊有字可显示，
 * 选择器一旦拿到网关真值就会整体替换，不会与网关目录混用。
 */
internal fun fallbackAgentPresets(activePresetId: String): List<LiveSession.AgentPresetItem> = listOf(
    LiveSession.AgentPresetItem("standard", "标准模式", "通用工具与平衡策略", activePresetId == "standard", true),
    LiveSession.AgentPresetItem("ptc", "PTC 模式", "适合复杂编程与代码任务", activePresetId == "ptc", true),
    LiveSession.AgentPresetItem("minimal", "极简模式", "精简工具集，响应更快", activePresetId == "minimal", true),
    LiveSession.AgentPresetItem("cordis", "创造模式", "完整扩展与自主探索", activePresetId == "cordis", true),
)
