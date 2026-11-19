package com.dsh.remote.ui.screens.chat

import com.dsh.remote.gateway.ChatTranscript
import com.dsh.remote.gateway.LiveSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * remote 侧适配器：把 mode 的复刻界面接到 LiveSession。
 * 只做映射，不改叶子 UI（TopBar / MessageList / InputBar / LeftSidebar / RightSidebar）。
 * 用法（GatewayApp.kt 聊天分支）：
 *   val dataSource = remember(live) { GatewayChatReplicaDataSource(live, scope) }
 *   ChatReplicaScreen(state, actions, dataSource)
 * 其中 state / actions 由 GatewayApp 现场拼（账号走 vm.registry.entries，
 * 文件夹走 live.listSessions() + live.workspaceState，轨迹走 itemsFlow 的映射）。
 *
 * 注意：itemsFlow 的元素是 ChatTranscript.ChatItem（kind 是 Kind 枚举），
 * 不是 LiveSession.ChatItem（role 是 String）——映射用 kind 判，别用 role。
 */
class GatewayChatReplicaDataSource(
    private val live: LiveSession,
    private val scope: CoroutineScope
) : ChatReplicaDataSource {

    override val messages: StateFlow<List<ReplicaMessage>> =
        live.itemsFlow
            .map { items -> items.mapNotNull { it.toReplicaMessage() } }
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    override val streaming: StateFlow<Boolean> =
        live.itemsFlow
            .map { items -> items.any { it.streaming } }
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), false)

    override suspend fun send(text: String) {
        live.prompt(text)
    }

    override fun cancel() {
        scope.launch { runCatching { live.cancel() } }
    }
}

/** ChatTranscript.ChatItem → ReplicaMessage（只取 User / Assistant / Tool 三种）。 */
internal fun ChatTranscript.ChatItem.toReplicaMessage(): ReplicaMessage? = when (kind) {
    ChatTranscript.Kind.User -> ReplicaMessage(text, isUser = true)
    ChatTranscript.Kind.Assistant -> if (text.isBlank()) null else ReplicaMessage(text, isUser = false)
    ChatTranscript.Kind.Tool -> {
        val info = tool ?: return null
        ReplicaMessage(
            text = info.name,
            isUser = false,
            card = ReplicaCard(
                title = info.name,
                subtitle = toolResult.takeIf { it.isNotBlank() } ?: info.arguments
            )
        )
    }
    // Thinking（推理中）/ Notice / Context 不单独成消息，推理过程走轨迹
    else -> null
}

/** ChatTranscript.ChatItem → TraceItem（右侧轨迹时间线用）。 */
internal fun ChatTranscript.ChatItem.toTraceItem(): TraceItem? = when (kind) {
    ChatTranscript.Kind.Tool -> TraceItem(
        TraceType.TOOL,
        buildString {
            val name = tool?.name ?: "tool"
            append(DshChatModel.toolDisplayTitle(name))
            val d = DshChatModel.liveToolDetail(name, tool?.arguments ?: "")
            if (d.isNotBlank()) append(" · ").append(d)
        }
    )
    ChatTranscript.Kind.Thinking -> {
        val clean = ChatTranscript.reasoningText(reasoning.takeIf { it.isNotBlank() } ?: text)
        clean.takeIf { it.isNotBlank() }?.let { TraceItem(TraceType.MODEL, it) }
    }
    ChatTranscript.Kind.Context -> if (contextKind.startsWith("time")) TraceItem(TraceType.TIME, text) else null
    else -> null
}
