package com.dsh.remote.gateway

/**
 * 本地先行（local-first / optimistic UI）意图层。
 *
 * 远端往返（局域网桥接、SSH 隧道、公网中转）常有几百毫秒到数秒的 RPC 延迟，
 * 若按钮点击后要等 Host 返回才刷新本地状态，操作观感就是「点了没反应」。
 * 这里把「用户意图」和「Host 真值」分开存：
 * - 点击瞬间写入意图，UI 立刻按意图渲染；
 * - RPC 返回后 Host 真值接管，意图按 seq 精确释放；
 * - 失败只回滚自己那一代意图，不会把用户后来的新点击一起抹掉。
 *
 * 并发语义：同一 key 后写覆盖先写（连点只保留最后一次意图）；
 * 旧请求失败时 `clear(key, oldSeq)` 因 seq 不匹配而不会影响新意图。
 */
internal class LocalFirstOverlay<K : Any, V : Any> {

    internal data class Entry<V>(val value: V, val seq: Long)

    private val lock = Any()
    private var seqGen = 0L
    private val entries = LinkedHashMap<K, Entry<V>>()

    /** 登记一条本地意图，返回用于精确回滚的代次。 */
    fun put(key: K, value: V): Long = synchronized(lock) {
        val seq = ++seqGen
        entries[key] = Entry(value, seq)
        seq
    }

    /** 只清除同一代次：更新一代的意图继续保留。 */
    fun clear(key: K, seq: Long) {
        synchronized(lock) {
            val cur = entries[key] ?: return
            if (cur.seq == seq) entries.remove(key)
        }
    }

    fun snapshot(): Map<K, V> = synchronized(lock) {
        entries.entries.associate { it.key to it.value.value }
    }

    fun snapshotWithSeq(): Map<K, Entry<V>> = synchronized(lock) { LinkedHashMap(entries) }

    fun isEmpty(): Boolean = synchronized(lock) { entries.isEmpty() }

    fun size(): Int = synchronized(lock) { entries.size }

    fun clearAll() {
        synchronized(lock) { entries.clear() }
    }
}

/**
 * 合并 Host 工作区真值与本地未确认意图。
 * 置顶列表保持有序：新置顶插到最前（与 Host `pinnedSessionIds` 的最新优先一致）。
 */
internal fun mergeWorkspaceOverlay(
    host: LiveSession.WorkspaceState,
    pinned: Map<String, Boolean>,
    archived: Map<String, Boolean>,
    renamedWorkspaces: Map<String, String> = emptyMap(),
    deletedWorkspaceIds: Set<String> = emptySet(),
): LiveSession.WorkspaceState {
    if (pinned.isEmpty() && archived.isEmpty() && renamedWorkspaces.isEmpty() && deletedWorkspaceIds.isEmpty()) return host
    var workspaces = host.workspaces
    if (deletedWorkspaceIds.isNotEmpty() || renamedWorkspaces.isNotEmpty()) {
        workspaces = workspaces
            .filterNot { it.workspaceId in deletedWorkspaceIds }
            .map { ws ->
                val nextTitle = renamedWorkspaces[ws.workspaceId]
                if (nextTitle != null && nextTitle != ws.title) ws.copy(title = nextTitle) else ws
            }
    }
    var pinnedIds = host.pinnedIds
    for ((sid, wantPinned) in pinned) {
        pinnedIds = if (wantPinned) {
            if (sid in pinnedIds) pinnedIds else listOf(sid) + pinnedIds
        } else {
            pinnedIds.filterNot { it == sid }
        }
    }
    var archivedIds = host.archivedIds
    for ((sid, wantArchived) in archived) {
        archivedIds = if (wantArchived) archivedIds + sid else archivedIds - sid
    }
    return host.copy(workspaces = workspaces, pinnedIds = pinnedIds, archivedIds = archivedIds)
}

/**
 * 合并队列（QueueDock）本地先行意图：
 * - removedIds：点击「移除」瞬间消失，不等 `session/updateQueue` + `session/projections` 两个 RTT；
 * - steeredIds：点击「立即插话 / 全部插话」瞬间转为 `steering` 状态；
 * - editedTexts：点击「保存修改」瞬间展示新文本。
 */
internal fun applyQueueOverlay(
    items: List<LiveSession.QueuedMessageItem>,
    removedIds: Set<String>,
    steeredIds: Set<String>,
    editedTexts: Map<String, String>,
): List<LiveSession.QueuedMessageItem> {
    if (removedIds.isEmpty() && steeredIds.isEmpty() && editedTexts.isEmpty()) return items
    return items.mapNotNull { item ->
        if (item.id in removedIds || (item.requestId != null && item.requestId in removedIds)) {
            return@mapNotNull null
        }
        var cur = item
        if (cur.id in steeredIds && cur.placement == "queued") {
            cur = cur.copy(placement = "steering")
        }
        val edited = editedTexts[cur.id]
        if (edited != null && edited != cur.text) {
            cur = cur.copy(text = edited)
        }
        cur
    }
}

/**
 * 会话栏底部交互卡片过滤：
 * 1. 已结算（`settled == true`）的历史卡片绝不再压在倒置列表底部（历史回复已有 transcript 记录）；
 * 2. 用户已点击提交/忽略/接受、正在同步服务端的卡片（`dismissedIds`）本地先行隐藏，失败再回滚。
 */
internal fun filterBottomActionableCards(
    cards: List<DshCards.Card>,
    dismissedCallIds: Set<String> = emptySet(),
): List<DshCards.Card> {
    if (cards.isEmpty()) return cards
    return cards.filter { !it.settled && it.callId !in dismissedCallIds }
}

/** 用本地未确认的重命名覆盖 Host 列表里的旧标题。 */
internal fun applyTitleOverlay(
    host: List<LiveSession.SessionSummary>,
    titles: Map<String, String>,
): List<LiveSession.SessionSummary> {
    if (titles.isEmpty()) return host
    return host.map { s ->
        val pending = titles[s.sessionId]
        if (pending != null && pending != s.title) s.copy(title = pending) else s
    }
}

/**
 * BOT 列表的抑制窗口合并：删除意图内的 BOT 不出现，停止意图内的按「已停止」渲染，
 * 聊天清空意图内的 `sessionId` 置空，编辑意图内的字段本地先行覆盖。
 * 数据源是 3 秒轮询快照，旧快照在 RPC 确认前会把已删/已停/已编辑的 BOT 画回来。
 */
internal fun filterBotSuppression(
    bots: List<BotModeModels.BotInfo>,
    deletedIds: Set<String>,
    stoppedIds: Set<String>,
    clearedChatBotIds: Set<String> = emptySet(),
    editedBots: Map<String, BotModeModels.BotDraft> = emptyMap(),
): List<BotModeModels.BotInfo> {
    if (deletedIds.isEmpty() && stoppedIds.isEmpty() && clearedChatBotIds.isEmpty() && editedBots.isEmpty()) return bots
    return bots.filterNot { it.id in deletedIds }.map { b ->
        var cur = b
        if (cur.id in stoppedIds && (cur.running || cur.queued > 0)) {
            cur = cur.copy(running = false, queued = 0)
        }
        if (cur.id in clearedChatBotIds && cur.sessionId.isNotBlank()) {
            cur = cur.copy(sessionId = "", running = false, queued = 0)
        }
        val edit = editedBots[cur.id]
        if (edit != null) {
            cur = cur.copy(
                name = edit.name.trim().ifBlank { cur.name },
                role = edit.role.trim(),
                instructions = edit.instructions.trim(),
                color = edit.avatar?.color?.takeIf { it.isNotBlank() } ?: edit.color.ifBlank { cur.color },
                sectionId = edit.sectionId.ifBlank { cur.sectionId },
                approvalPolicy = edit.approvalPolicy.ifBlank { cur.approvalPolicy },
                model = edit.model,
                avatar = edit.avatar ?: cur.avatar,
            )
        }
        cur
    }
}

/**
 * 群聊列表的本地先行抑制：删除中隐藏，暂停/恢复/停止中立即切换状态。
 */
internal fun filterRoomSuppression(
    rooms: List<BotModeModels.BotRoomInfo>,
    deletedIds: Set<String>,
    statusOverrides: Map<String, String> = emptyMap(),
): List<BotModeModels.BotRoomInfo> {
    if (deletedIds.isEmpty() && statusOverrides.isEmpty()) return rooms
    return rooms.filterNot { it.id in deletedIds }.map { r ->
        val nextStatus = statusOverrides[r.id]
        if (nextStatus != null) {
            val isStoppedOrPaused = nextStatus == "stopped" || nextStatus == "paused" || nextStatus == "idle"
            r.copy(
                status = nextStatus,
                running = nextStatus == "running",
                stopping = nextStatus == "stopped",
                currentSpeakerId = if (isStoppedOrPaused) "" else r.currentSpeakerId,
                speakingBotIds = if (isStoppedOrPaused) emptyList() else r.speakingBotIds,
            )
        } else r
    }
}

/**
 * 例程列表的本地先行抑制：删除中隐藏，开关切换中立刻反映 enabled。
 */
internal fun filterRoutineSuppression(
    routines: List<BotModeModels.BotRoutine>,
    deletedIds: Set<String>,
    enabledOverrides: Map<String, Boolean> = emptyMap(),
): List<BotModeModels.BotRoutine> {
    if (deletedIds.isEmpty() && enabledOverrides.isEmpty()) return routines
    return routines.filterNot { it.id in deletedIds }.map { r ->
        val en = enabledOverrides[r.id]
        if (en != null && en != r.enabled) r.copy(enabled = en) else r
    }
}
