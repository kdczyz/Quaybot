package com.dsh.remote.gateway

import kotlinx.serialization.json.JsonObject

/**
 * BOT 模式（对接 `@local/dsh-botmode` Host 插件）的数据模型定义。
 * 所有内容均经 DSH 网关 `/botmode/api/...` 同源鉴权通道转发。
 */
object BotModeModels {
    val PRESET_COLORS = listOf(
        "#4d6bfe",
        "#2f9e6e",
        "#d97706",
        "#c2410c",
        "#7c3aed",
        "#0e7490",
        "#be185d",
        "#4b5563",
    )

    data class BotSection(
        val id: String,
        val name: String,
        val nameZh: String = "",
        val order: Int = 0,
    ) {
        val displayName: String get() = nameZh.ifBlank { name }
    }

    data class BotModelBinding(
        val provider: String = "",
        val model: String = "",
        val reasoningEffort: String = "",
    ) {
        val isCustom: Boolean get() = provider.isNotBlank() && model.isNotBlank()
        val displayLabel: String
            get() = if (isCustom) "$provider/$model" else "DSH 默认"
    }

    /**
     * 与 `@local/dsh-botmode` 服务端 `normalizeAvatar` / BotScreen `BotAvatarBody` /
     * 本地 `BotAvatarPrefs` 1:1 字段对齐的 12 字段形象契约。
     */
    data class BotAvatarConfig(
        val avatarId: String = "mochi",
        val customJson: String = "",
        val color: String = "#ff8a1f",
        val eyeColor: String = "#1b1b1b",
        val material: String = "flat",
        val clay: Boolean = true,
        val yaw: Float = 0f,
        val pitch: Float = 0f,
        val orbit: Boolean = false,
        val badge: Boolean = false,
        val depth: Float = 6f,
        val followPointer: Boolean = true,
    )

    data class BotAvatarCatalogItem(
        val id: String,
        val name: String,
        val definitionJson: String = "",
    )

    data class BotAvatarPalette(
        val id: String = "",
        val name: String = "",
        val color: String = "",
        val eyeColor: String = "",
        val accent: String = "",
    )

    data class BotAvatarCatalogInfo(
        val version: Int = 1,
        val defaultAvatarId: String = "mochi",
        val defaultColor: String = "#ff8a1f",
        val defaultEyeColor: String = "#1b1b1b",
        val items: List<BotAvatarCatalogItem> = emptyList(),
        val palettes: List<BotAvatarPalette> = emptyList(),
    )

    data class BotAvatarUpdateResult(
        val botId: String,
        val avatar: BotAvatarConfig,
        val bot: BotInfo? = null,
        val state: BotModeSnapshot? = null,
    )

    data class BotInfo(
        val id: String,
        val name: String,
        val role: String = "",
        val instructions: String = "",
        val color: String = "#4d6bfe",
        val avatar: BotAvatarConfig? = null,
        val sectionId: String = "general",
        val hidden: Boolean = false,
        val pinned: Boolean = false,
        val order: Int = 0,
        val dir: String = "",
        val sessionId: String = "",
        val model: BotModelBinding = BotModelBinding(),
        val approvalPolicy: String = "ask",
        val running: Boolean = false,
        val queued: Int = 0,
        val inRoom: Boolean = false,
        val activeRoomId: String = "",
        val lastTurnAt: String = "",
        val lastReply: String = "",
        val lastError: String = "",
    )

    data class BotScreenStatus(
        val botId: String,
        val state: String = "STOPPED",
        val healthy: Boolean = false,
        val display: String = "",
        val memoryBytes: Long = 0L,
        val error: String = "",
        val slot: Int = 0,
        val wsPort: Int = 0,
        val avatar: BotAvatarConfig? = null,
    ) {
        val isRunning: Boolean get() = healthy && state != "STOPPED"
        val isFrozen: Boolean get() = state == "FROZEN"
        val needsHuman: Boolean get() = state == "NEED_HUMAN" || state == "HUMAN_TAKEOVER"
    }

    data class BotScreenGatewayInfo(
        val available: Boolean = false,
        val gatewayUrl: String = "",
        val autoStartable: Boolean = false,
        val starting: Boolean = false,
        val error: String = "",
    )

    data class BotRoutine(
        val id: String,
        val botId: String,
        val botName: String = "",
        val name: String,
        val prompt: String,
        val cron: String,
        val enabled: Boolean = true,
        val lastRunAt: String = "",
        val nextAt: String = "",
        val lastStatus: String = "",
    )

    data class BotApproval(
        val id: String,
        val botId: String,
        val botName: String = "",
        val roomId: String = "",
        val toolName: String = "",
        val reason: String = "",
        val createdAt: String = "",
    )

    data class BotQuestionOption(
        val label: String,
        val description: String = "",
    )

    data class BotQuestionItem(
        val id: String,
        val header: String = "",
        val question: String,
        val detail: String = "",
        val multiSelect: Boolean = false,
        val options: List<BotQuestionOption> = emptyList(),
    )

    data class BotQuestion(
        val id: String,
        val botId: String,
        val botName: String = "",
        val roomId: String = "",
        val questions: List<BotQuestionItem> = emptyList(),
        val createdAt: String = "",
    )

    data class BotScreenHelp(
        val id: String,
        val botId: String,
        val botName: String = "",
        val roomId: String = "",
        val category: String = "manual",
        val reason: String = "",
        val state: String = "NEED_HUMAN",
        val createdAt: String = "",
    )

    data class BotScreenFile(
        val name: String,
        val size: Long = 0L,
        val mtime: Double = 0.0,
    )

    /**
     * 经 BotScreen / Host 网关托管的 Agent 回复产物与交付物元信息
     * （对接 `/botmode/api/artifacts*` 与 `/api/artifacts*`）。
     */
    data class BotArtifact(
        val id: String,
        val botId: String = "",
        val botName: String = "",
        val roomId: String = "",
        val roomName: String = "",
        val messageId: String = "",
        val title: String = "",
        val filename: String = "",
        val kind: String = "artifact", // artifact | deliverable | file
        val artifactType: String = "",
        val mimeType: String = "application/octet-stream",
        val sizeBytes: Long = 0L,
        val sha256: String = "",
        val sourcePath: String = "",
        val downloadUrl: String = "",
        val createdAt: String = "",
        val source: String = "", // gateway | host
    ) {
        val displayTitle: String
            get() = title.ifBlank { filename.ifBlank { id } }
        val effectiveFilename: String
            get() = filename.ifBlank { title.ifBlank { "$id.bin" } }
    }

    /** 经网关下载返回的产物字节与响应头元信息。 */
    data class DownloadedArtifact(
        val artifactId: String,
        val botId: String = "",
        val filename: String,
        val mimeType: String = "application/octet-stream",
        val bytes: ByteArray,
        val sha256: String = "",
        val source: String = "", // gateway | host-fallback
        val kind: String = "",
        val artifactType: String = "",
        val isPartial: Boolean = false,
    )

    data class BotReasoningEffort(
        val id: String,
        val name: String,
    )

    data class BotModelEntry(
        val id: String,
        val name: String,
        val vision: Boolean? = null,
        val reasoningEfforts: List<BotReasoningEffort> = emptyList(),
    )

    data class BotModelGroup(
        val id: String,
        val name: String,
        val models: List<BotModelEntry> = emptyList(),
    )

    data class BotModelCatalog(
        val defaultSelection: BotModelBinding? = null,
        val groups: List<BotModelGroup> = emptyList(),
    )

    data class BotRoomMember(
        val id: String,
        val name: String,
        val role: String = "",
        val color: String = "#4d6bfe",
        val avatar: BotAvatarConfig? = null,
    )

    data class BotRoomMessage(
        val id: String,
        val kind: String = "bot", // user | bot | system
        val botId: String = "",
        val botName: String = "",
        val color: String = "#4d6bfe",
        val text: String = "",
        val at: String = "",
        val seq: Int = 0,
    )

    data class BotRoomInfo(
        val id: String,
        val name: String,
        val color: String = "#d97706",
        val purpose: String = "",
        val notes: String = "",
        val workDir: String = "",
        val memberIds: List<String> = emptyList(),
        val members: List<BotRoomMember> = emptyList(),
        val mode: String = "auto",
        val leadBotId: String = "",
        val status: String = "idle",
        val running: Boolean = false,
        val stopping: Boolean = false,
        val needsYou: Boolean = false,
        val pausedReason: String = "",
        val currentSpeakerId: String = "",
        val speakingBotIds: List<String> = emptyList(),
        val transcript: List<BotRoomMessage> = emptyList(),
        val updatedAt: String = "",
    )

    data class BotRoomDraft(
        val name: String,
        val memberIds: List<String>,
        val mode: String = "auto",
        val leadBotId: String = "",
        val purpose: String = "",
        val color: String = "#d97706",
    )

    data class BotModeSnapshot(
        val supported: Boolean = true,
        val version: Int = 0,
        val sections: List<BotSection> = emptyList(),
        val bots: List<BotInfo> = emptyList(),
        val rooms: List<BotRoomInfo> = emptyList(),
        val screens: Map<String, BotScreenStatus> = emptyMap(),
        val screenGateway: BotScreenGatewayInfo = BotScreenGatewayInfo(),
        val routines: List<BotRoutine> = emptyList(),
        val approvals: List<BotApproval> = emptyList(),
        val questions: List<BotQuestion> = emptyList(),
        val screenHelps: List<BotScreenHelp> = emptyList(),
        val artifacts: List<BotArtifact> = emptyList(),
        val error: String = "",
    ) {
        val visibleBots: List<BotInfo> get() = bots.filter { !it.hidden }
    }

    data class BotDraft(
        val name: String,
        val role: String = "",
        val instructions: String = "",
        val color: String = "#4d6bfe",
        val sectionId: String = "general",
        val model: BotModelBinding = BotModelBinding(),
        val approvalPolicy: String = "ask",
        val avatar: BotAvatarConfig? = null,
        val avatarRandom: Boolean = false,
    )

    data class UploadedBotImage(
        val attachmentId: String,
        val mediaType: String,
    )

    data class BotScreenPreviewFrame(
        val bytes: ByteArray,
        val width: Int = 1280,
        val height: Int = 720,
        val pointerX: Int? = null,
        val pointerY: Int? = null,
        val frozen: Boolean = false,
    )

    data class BotCommandResult(
        val state: BotModeSnapshot,
        val result: JsonObject? = null,
        val bot: BotInfo? = null,
    )
}
