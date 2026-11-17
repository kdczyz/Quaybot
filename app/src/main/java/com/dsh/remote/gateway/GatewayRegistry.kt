package com.dsh.remote.gateway

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 连接类型：SSH 托管隧道 / Remote Gateway 直连。 */
@Serializable
enum class ConnectionKind {
    @SerialName("ssh") SSH,
    @SerialName("gateway") GATEWAY,
}

/**
 * 从用户输入自动识别连接类型。
 * - `http://` / `https://` 开头，或形如 host:port/path 且带 URL 特征 → GATEWAY（本地部署版/直连）
 * - `user@host` / `user@host:port`，或纯 host:port / host → SSH（客户端托管隧道）
 * - 显式 scheme `ssh://` → SSH
 */
fun detectConnectionKind(input: String): ConnectionKind {
    val s = input.trim()
    return when {
        s.startsWith("http://", true) || s.startsWith("https://", true) -> ConnectionKind.GATEWAY
        s.startsWith("ssh://", true) -> ConnectionKind.SSH
        // user@host(:port) —— 典型 SSH 记法
        Regex("^[^@\\s/]+@[^@\\s/]+").containsMatchIn(s) -> ConnectionKind.SSH
        // 裸 host:port 或 host（无 scheme、无路径）—— 默认按 SSH 主机处理
        Regex("^[A-Za-z0-9._:-]+(?:/.*)?$").matches(s) && !s.contains("?") -> ConnectionKind.SSH
        else -> ConnectionKind.GATEWAY
    }
}

/**
 * 一条命名网关连接（学 Hermes Desktop 的 Gateway Registry）。
 * name 大小写不敏感唯一。
 */
@Serializable
data class GatewayEntry(
    val id: String,
    val kind: ConnectionKind,
    val name: String,
    // --- SSH 连接字段 ---
    /** user@host:port 形式 */
    val sshHost: String = "",
    /** 远端 dsh 可执行文件全路径；空 = 自动探测（非交互 shell PATH 常不同） */
    val dshPath: String = "",
    /** 远端网关监听端口；0 = 自动挑空闲端口 */
    val remotePort: Int = 0,
    /** 本地转发端口；0 = 自动挑空闲端口（刻意异于远端口，避免撞本机已有实例） */
    val localPort: Int = 0,
    /** SSH 密码认证（可选）；与 keyName 二选一。随注册表一起加密落盘 */
    val password: String = "",
    /** 关联导入的私钥文件名（可选）；空 = 用密码或扫描全部已导入密钥 */
    val keyName: String = "",
    /**
     * 接管已有实例：远端若存在「用别的命令启动」的 dsh 网关，照样接管复用，
     * 不报错、尽量不重启进程（重启会打断该实例上正在跑的会话）。
     */
    val adopt: Boolean = false,
    // --- Remote Gateway 连接字段 ---
    /** 对外通告根 URL，可含挂载前缀，如 https://dsh.example.com/dsh/ */
    val url: String = "",
    /** launch token 只在配对瞬间出现；换 cookie 后立即清空，绝不持久化落盘 */
    val launchToken: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val lastTestedAt: Long = 0,
    val lastTestSummary: String = "",
)

/** 客户端网关注册表。 */
@Serializable
data class GatewayRegistry(val entries: List<GatewayEntry> = emptyList()) {
    fun find(id: String): GatewayEntry? = entries.firstOrNull { it.id == id }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        fun decode(text: String): GatewayRegistry = runCatching { json.decodeFromString<GatewayRegistry>(text) }
            .getOrDefault(GatewayRegistry())
    }

    fun encode(): String = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }.encodeToString(this)
}
