package com.dsh.remote.gateway

import kotlinx.serialization.json.JsonObject

/**
 * BOT 模式（对接 `@local/dsh-botmode` Host 插件）的数据模型定义。
 * 所有内容均经 DSH 网关 `/botmode/api/...` 同源鉴权通道转发。
 */
object BotModeModels {
    /** BOT 模式的网关插件包名（npm），BOT 页缺少它时可一键安装最新版。 */
    const val PLUGIN_PACKAGE = "dsh-quay-bot"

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
        val avatarId: String = "shape-sphere",
        val customJson: String = "",
        val color: String = "#ff8a1f",
        val eyeColor: String = "#1b1b1b",
        val material: String = "clay",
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
        /**
         * 注意：gateway 的 `/api/screens/{id}` 只回 state / holder / epoch / viewers，**从不返回 healthy**，
         * 因此旧判断 `healthy && state != "STOPPED"` 在本环境恒为 false，画面会永久停在「正在获取画面…」。
         * 这里以 state 为准：只要不是 STOPPED、且拿到了非空 state，就认为屏幕在跑，实际取帧失败再自然降级。
         */
        val isRunning: Boolean get() = state.isNotBlank() && state != "STOPPED"
        val isFrozen: Boolean get() = state == "FROZEN"
        val needsHuman: Boolean get() = state == "NEED_HUMAN" || state == "HUMAN_TAKEOVER"
    }

    data class VmMirrorProbe(
        val id: String = "",
        val name: String = "",
        val region: String = "global",
        val baseUrl: String = "",
        val reachable: Boolean = false,
        val latencyMs: Int? = null,
        val selected: Boolean = false,
    )

    data class VmProvisioningState(
        val phase: String = "idle",
        val artifact: String = "",
        val mirrorName: String = "",
        val mirrorRegion: String = "",
        val mirrorLatencyMs: Int? = null,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = 0L,
        val percent: Double? = null,
        val speedBps: Long = 0L,
        val etaSec: Int? = null,
        val message: String = "",
        val error: String = "",
        val mirrors: List<VmMirrorProbe> = emptyList(),
    ) {
        val isActive: Boolean
            get() = phase in setOf(
                "probing",
                "probing_mirrors",
                "downloading",
                "verifying",
                "extracting",
                "importing",
                "installing_wsl",
                "signing",
                "booting",
            )
    }

    data class BotScreenGatewayInfo(
        val available: Boolean = false,
        val gatewayUrl: String = "",
        val autoStartable: Boolean = false,
        val starting: Boolean = false,
        val error: String = "",
        val backend: String = "",
        val platformStatus: String = "",
        val fixHint: String = "",
        val canOneClickSetup: Boolean = false,
        val vmProvisioning: VmProvisioningState? = null,
        val mirrors: List<VmMirrorProbe> = emptyList(),
    ) {
        val isManagedVm: Boolean
            get() = backend == "win-wsl2-microvm" || backend == "macos-vz-microvm"
        val isWindowsWsl2: Boolean
            get() = backend == "win-wsl2-microvm"
        val backendBadge: String
            get() = when (backend) {
                "win-wsl2-microvm" -> "Win WSL2"
                "macos-vz-microvm" -> "macOS VM"
                else -> ""
            }
        val effectiveMirrors: List<VmMirrorProbe>
            get() = vmProvisioning?.mirrors?.takeIf { it.isNotEmpty() } ?: mirrors
    }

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

    /** 宿主 `terminal.start` 返回的独立 PTY 会话信息（cwd 即该 Bot 的工作区目录）。 */
    data class BotTerminalSession(
        val sessionId: String,
        val cwd: String = "",
        val cols: Int = 0,
        val rows: Int = 0,
        val wsUrl: String = "",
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

    /**
     * 网关主目录文件浏览器单条目录项（对接 `GET /botmode/api/home-files/list`）。
     * [path] 始终是相对宿主机用户主目录的 POSIX 路径。
     */
    data class HomeFileEntry(
        val name: String,
        val kind: String = "file", // dir | file | other
        val size: Long = 0L,
        val mtimeMs: Long = 0L,
        val mimeType: String = "",
        val path: String = "",
    ) {
        val isDir: Boolean get() = kind == "dir"
        val isFile: Boolean get() = kind == "file"
        val extension: String
            get() {
                val dot = name.lastIndexOf('.')
                return if (dot > 0 && dot + 1 < name.length) name.substring(dot + 1).lowercase() else ""
            }
    }

    /** 网关主目录文件访问权限配置（对接 `GET/PUT /botmode/api/home-files/config`）。 */
    data class HomeFilesAccessConfig(
        val enabled: Boolean = true,
        val allowRoot: Boolean = true,
        val allowedPaths: List<String> = emptyList(),
    )

    /** 网关主目录文件夹列表响应（对接 `GET /botmode/api/home-files/list?path=...`）。 */
    data class HomeFilesListing(
        val root: String = "",
        val path: String = "",
        val absPath: String = "",
        val parent: String? = null,
        val items: List<HomeFileEntry> = emptyList(),
        val truncated: Boolean = false,
    )

    /** 网关返回 403 拒绝访问主目录文件时携带的权限上下文。 */
    class HomeFilesAccessDeniedException(
        message: String,
        val access: HomeFilesAccessConfig? = null,
    ) : IllegalStateException(message)

    /** 经网关远程下载的宿主机文件或文件夹 ZIP 字节与元数据（仅用于小文件在线预览）。 */
    data class DownloadedHomeFile(
        val path: String,
        val filename: String,
        val mimeType: String = "application/octet-stream",
        val bytes: ByteArray,
        val isZip: Boolean = false,
        val fileCount: Int = 0,
        val truncated: Boolean = false,
    )

    /** 经网关流式落盘下载的宿主机文件或文件夹 ZIP 元数据（不持有大体积字节数组）。 */
    data class DownloadedHomeFileMeta(
        val path: String,
        val filename: String,
        val mimeType: String = "application/octet-stream",
        val sizeBytes: Long = 0L,
        val isZip: Boolean = false,
        val fileCount: Int = 0,
        val truncated: Boolean = false,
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
        val defaultEffort: String = "",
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
        /** 消息级形象（网关在消息里直接下发 avatar 时优先用它，兼容不回填 members 的实现）。 */
        val avatar: BotAvatarConfig? = null,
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
        val notes: String = "",
        val workDir: String = "",
        val color: String = "#d97706",
    )

    data class VaultEntrySummary(
        val entryId: String,
        val origin: String,
        val originAvailable: Boolean,
        val username: String,
        val originKind: String,
        val createdAt: String,
        val updatedAt: String,
        val lastUsedAt: String,
        val useCount: Int,
        val loginMethod: String = VaultLoginMethod.PASSWORD.id,
        val loginMethodCustom: String = "",
        val loginMethodLabel: String = VaultLoginMethod.formatLabel(loginMethod, loginMethodCustom),
        val hasPassword: Boolean = VaultLoginMethod.fromId(loginMethod)?.requiresPassword ?: true,
        val loginPrompt: String = "",
    )

    /** vault `status`：这个来源是否已在库里、对应哪个账号与登录方式。永远不含密码。 */
    data class VaultPresence(
        val present: Boolean = false,
        val username: String = "",
        val scope: String = "all_bots",
        val loginMethod: String = "",
        val loginMethodCustom: String = "",
        val loginMethodLabel: String = "",
        val hasPassword: Boolean = true,
        val loginPrompt: String = "",
    )

    /** vault `fill`：只回状态与指纹，明文只在 vault 进程内合成按键。 */
    data class VaultFillOutcome(
        val entryId: String = "",
        val fingerprint: String = "",
        val scope: String = "all_bots",
    )

    /** vault `audit`：一条记录的调用轨迹。只有事件名、时间与不透明 id，永远没有内容。 */
    data class VaultAuditRecord(
        val ts: String = "",
        val action: String = "",
        val actor: String = "",
        val botId: String = "",
        val error: String = "",
    )

    data class HostScreenInfo(
        val enabled: Boolean = false,
        val available: Boolean = false,
        val running: Boolean = false,
        val platform: String = "",
        val viewers: Int = 0,
        val holderClientId: String = "",
        val holderLabel: String = "",
        val activeCodec: String = "",
        val hw: Boolean = false,
        val width: Int = 0,
        val height: Int = 0,
        val fps: Int = 30,
    )

    data class BotModeSnapshot(
        val supported: Boolean = true,
        val version: Int = 0,
        val sections: List<BotSection> = emptyList(),
        val bots: List<BotInfo> = emptyList(),
        val rooms: List<BotRoomInfo> = emptyList(),
        val screens: Map<String, BotScreenStatus> = emptyMap(),
        val screenGateway: BotScreenGatewayInfo = BotScreenGatewayInfo(),
        val hostScreen: HostScreenInfo? = null,
        val routines: List<BotRoutine> = emptyList(),
        val approvals: List<BotApproval> = emptyList(),
        val questions: List<BotQuestion> = emptyList(),
        val screenHelps: List<BotScreenHelp> = emptyList(),
        val artifacts: List<BotArtifact> = emptyList(),
        val error: String = "",
    ) {
        val visibleBots: List<BotInfo> get() = bots.filter { !it.hidden }
    }

    /**
     * dsh-quay-bot `system.config` 的移动端投影。
     * 敏感字段（adminToken / pushToken）只由 dsh 保管，这里不读取、不展示、不回填。
     */
    data class BotSystemConfig(
        val enabled: Boolean = true,
        val gatewayUrl: String = "",
        val effectiveGatewayUrl: String = "",
        val diskPaths: List<String> = listOf("/"),
        val refreshIntervalSec: Int = 2,
        val frameRate: Int = 30,
        val qualityMode: String = "high",
        val pushUrl: String = "",
        val pushIntervalSec: Int = 30,
        val gatewaySynced: Boolean? = null,
        val gatewayError: String = "",
    )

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
        val width: Int = 0,
        val height: Int = 0,
        val bytes: Long = 0L,
        val name: String = "",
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

    /** 一个 BOT 的会话槽位：primary 主会话 + 若干 child 子会话。 */
    data class ChatSlot(
        val id: String = "",
        val kind: String = "primary",
        val title: String = "",
        val sessionId: String = "",
        val createdAt: String = "",
        val updatedAt: String = "",
        val archived: Boolean = false,
    ) {
        val isPrimary: Boolean get() = kind == "primary" || id == "primary"
    }

    /** 一条归档 / 删除记录（来自 /botmode/api/chats 的 archives）。 */
    data class ChatArchive(
        val kind: String = "archive",
        val botId: String = "",
        val chatId: String = "",
        val sessionId: String = "",
        val title: String = "",
        val archivedAt: String = "",
        val deletedAt: String = "",
        val stamp: String = "",
        val count: Int = 0,
    ) {
        val isDelete: Boolean get() = kind == "delete"
    }

    /** GET /botmode/api/chats 的响应。 */
    data class BotChatsInfo(
        val botId: String = "",
        val chats: List<ChatSlot> = emptyList(),
        val archives: List<ChatArchive> = emptyList(),
    )

    /** BOT 模式插件一键安装的阶段（BOT 页「网关未启用 BOT 模式」卡片内展示）。 */
    enum class BotPluginInstallPhase {
        /** 尚未发起安装。 */
        Idle,

        /** 正在向网关查询注册表最新版本。 */
        Checking,

        /** 网关宿主机正在下载并安装插件包。 */
        Installing,

        /** 安装完成，正在等待网关加载 `/botmode/api/…` 服务。 */
        Verifying,

        /** 已安装且网关已开始提供 BOT 服务。 */
        Done,

        /** 安装或生效失败。 */
        Failed,
    }

    /**
     * `dsh-quay-bot` 插件的一键安装状态：
     * 从「未安装」到「已生效」的完整进度，全部由 BOT 页的安装按钮驱动。
     */
    data class BotPluginInstall(
        val phase: BotPluginInstallPhase = BotPluginInstallPhase.Idle,
        val packageName: String = PLUGIN_PACKAGE,
        /** 解析到的注册表最新版本；旧网关不支持 inspect 时为空。 */
        val latestVersion: String? = null,
        /** 当前阶段的说明文字。 */
        val message: String? = null,
        /** 失败原因。 */
        val error: String? = null,
    ) {
        val busy: Boolean
            get() = phase == BotPluginInstallPhase.Checking ||
                phase == BotPluginInstallPhase.Installing ||
                phase == BotPluginInstallPhase.Verifying

        val done: Boolean get() = phase == BotPluginInstallPhase.Done

        val failed: Boolean get() = phase == BotPluginInstallPhase.Failed

        /** 按钮文案：未安装时点一次即装上最新版。 */
        val buttonLabel: String
            get() = when (phase) {
                BotPluginInstallPhase.Idle ->
                    if (latestVersion.isNullOrBlank()) "一键从 npm 安装 $packageName 最新版"
                    else "一键从 npm 安装 $packageName v$latestVersion"
                BotPluginInstallPhase.Checking -> "正在向 npm 查询最新版本…"
                BotPluginInstallPhase.Installing ->
                    if (latestVersion.isNullOrBlank()) "正在从 npm 安装 $packageName…" else "正在从 npm 安装 $packageName v$latestVersion…"
                BotPluginInstallPhase.Verifying -> "正在等待网关加载 BOT 服务…"
                BotPluginInstallPhase.Done -> "重新连接 BOT 服务"
                BotPluginInstallPhase.Failed -> "重新从 npm 安装 $packageName 最新版"
            }
    }
}
