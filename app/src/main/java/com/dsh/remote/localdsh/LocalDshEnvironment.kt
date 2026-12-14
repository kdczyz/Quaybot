package com.dsh.remote.localdsh

import android.content.Context
import android.os.StatFs
import com.dsh.remote.net.GatewayHttpClient
import com.dsh.remote.net.MemoryCookieJar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/**
 * 本机 DSH 安装清单（持久化于 `filesDir/local-dsh/state/meta.json`）。
 */
@Serializable
data class LocalDshMeta(
    val installedAt: Long = 0L,
    val abi: String = "",
    val ubuntuVersion: String = "",
    val nodeVersion: String = "",
    val dshVersion: String = "",
    val preferredPort: Int = DEFAULT_LOCAL_DSH_PORT,
    /** 分层基础包版本（Ubuntu + Node.js 组合标识，用于判断是否需要增量更新基础层）。 */
    val baseVersion: String = "",
    /** 安装来源："bundle"（预构建整包极速装）或 "npm"（官方 npm 源回退装）。 */
    val installSource: String = "npm",
) {
    companion object {
        const val DEFAULT_LOCAL_DSH_PORT = 3080
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun read(file: File): LocalDshMeta? = runCatching {
            if (!file.isFile) return null
            json.decodeFromString<LocalDshMeta>(file.readText())
        }.getOrNull()

        fun write(file: File, meta: LocalDshMeta) {
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(meta))
        }
    }
}

/**
 * 手机本机 DSH 环境探测结果。
 */
sealed class LocalDshDetectionResult {
    /**
     * App 内置的本机 DSH 正在运行，可直接复用并绑定连接。
     */
    data class ManagedRunning(
        val port: Int,
        val token: String,
        val dshVersion: String,
        val nodeVersion: String,
    ) : LocalDshDetectionResult()

    /**
     * App 私有目录已部署完整本机 DSH（rootfs + Node 24 + `@deepseek-ai/dsh`），但当前进程未启动。
     * 直接拉起自托管服务并绑定连接即可，无需重新下载。
     */
    data class ManagedInstalled(
        val dshVersion: String,
        val nodeVersion: String,
        val preferredPort: Int,
    ) : LocalDshDetectionResult()

    /**
     * 探测到手机本机 `127.0.0.1` 已有其他进程运行的 DSH 网关（例如 Termux / DSHA）。
     */
    data class ExternalRunning(
        val port: Int,
        val url: String,
        val needsToken: Boolean,
        val managedAlsoInstalled: Boolean,
    ) : LocalDshDetectionResult()

    /**
     * 手机尚未安装本机 DSH（或上次部署未完成），需要一键下载部署。
     */
    data class NotInstalled(
        val abi: String,
        val abiSupported: Boolean,
        val prootAssetsReady: Boolean,
        val hasPartialRootfs: Boolean,
        val hasNode: Boolean,
        val freeStorageMb: Long,
    ) : LocalDshDetectionResult()
}

/**
 * 手机端本机 DSH 环境检测器：
 * 1. 先检查本 App 自托管的 `LocalDshRuntime` 是否已在运行且端口健康；
 * 2. 检查 App 私有目录是否已完整部署 rootfs + Node.js + `@deepseek-ai/dsh`；
 * 3. 探测本机 `127.0.0.1` 常见端口上是否已有外部 DSH 网关在线（Termux / DSHA 等）；
 * 4. 均未发现则返回 [LocalDshDetectionResult.NotInstalled]，附带架构与可用空间诊断。
 */
object LocalDshEnvironment {

    /** 探测外部本机 DSH 时扫描的默认端口列表（3080 为 DSH 默认端口）。 */
    val EXTERNAL_PROBE_PORTS = listOf(3080, 3081, 3088, 3090)

    /** 建议最少可用空间（MB）：Ubuntu Base ~80MB + Node 24 ~150MB + DSH & npm 缓存 ~250MB。 */
    const val MIN_RECOMMENDED_FREE_MB = 600L

    /**
     * 同步判断 App 私有目录中的本机 DSH 是否**完整**就绪。
     * 必须同时校验各阶段完成标记（`.rootfs-ready` / `.node-ready` / `.dsh-ready` / `meta.json`），
     * 避免上次 `npm install` 中途中断/失败残留半成品目录时被误判为“已安装”而直接启动报错。
     */
    fun isManagedInstalled(paths: LocalDshPaths): Boolean {
        if (!paths.hasNativeProotAssets()) return false
        val hasRootfs = paths.rootfsReadyMarker.isFile &&
            (File(paths.rootfsDir, "bin/sh").exists() || File(paths.rootfsDir, "usr/bin/sh").exists())
        val hasNode = paths.nodeReadyMarker.isFile && paths.nodeBinaryHostFile.isFile
        val hasDsh = paths.dshReadyMarker.isFile &&
            paths.metaFile.isFile &&
            (paths.dshBinHostFile.exists() || paths.dshEntryJsHostFile.isFile)
        return hasRootfs && hasNode && hasDsh
    }

    /** 读取已安装 `@deepseek-ai/dsh` 的版本号（优先 package.json，兜底 meta.json）。 */
    fun readInstalledDshVersion(paths: LocalDshPaths): String {
        runCatching {
            val pkg = paths.dshPackageJsonHostFile
            if (pkg.isFile) {
                val text = pkg.readText()
                Regex(""""version"\s*:\s*"([^"]+)"""").find(text)?.groupValues?.getOrNull(1)?.let {
                    if (it.isNotBlank()) return it
                }
            }
        }
        return LocalDshMeta.read(paths.metaFile)?.dshVersion.orEmpty()
    }

    /** 完整异步探测流程。 */
    suspend fun detect(
        context: Context,
        preferredPort: Int = LocalDshMeta.DEFAULT_LOCAL_DSH_PORT,
    ): LocalDshDetectionResult = withContext(Dispatchers.IO) {
        val paths = LocalDshPaths.from(context)
        val meta = LocalDshMeta.read(paths.metaFile)

        // 1) 若本 App 托管进程已在线且健康，直接返回复用
        val running = LocalDshRuntime.currentEndpointIfAlive()
        if (running != null && isTcpOpen("127.0.0.1", running.port, timeoutMs = 400)) {
            return@withContext LocalDshDetectionResult.ManagedRunning(
                port = running.port,
                token = running.token,
                dshVersion = readInstalledDshVersion(paths).ifBlank { meta?.dshVersion.orEmpty() },
                nodeVersion = meta?.nodeVersion.orEmpty(),
            )
        }

        val managedInstalled = isManagedInstalled(paths)

        // 2) 若本机 127.0.0.1 已有外部 DSH 网关在运行，并发快速扫描发现（耗时压缩至单次超时以内）
        if (!managedInstalled) {
            val portsToScan = buildList {
                if (preferredPort in 1024..65535) add(preferredPort)
                EXTERNAL_PROBE_PORTS.forEach { if (it !in this) add(it) }
            }
            val found = coroutineScope {
                portsToScan.map { port ->
                    async(Dispatchers.IO) {
                        probeExternalDsh(port)?.let { port to it }
                    }
                }.awaitAll().firstOrNull { it != null }
            }
            if (found != null) {
                val (port, probed) = found
                return@withContext LocalDshDetectionResult.ExternalRunning(
                    port = port,
                    url = "http://127.0.0.1:$port",
                    needsToken = probed == GatewayHttpClient.HttpLegResult.NEEDS_TOKEN,
                    managedAlsoInstalled = false,
                )
            }
        }

        // 3) App 私有目录已有完整本机 DSH：可直接启动自托管并绑定
        if (managedInstalled) {
            return@withContext LocalDshDetectionResult.ManagedInstalled(
                dshVersion = readInstalledDshVersion(paths).ifBlank { meta?.dshVersion.orEmpty() },
                nodeVersion = meta?.nodeVersion.orEmpty(),
                preferredPort = meta?.preferredPort?.takeIf { it in 1024..65535 } ?: preferredPort,
            )
        }

        // 4) 未安装：返回设备兼容性与磁盘空间信息
        val freeMb = availableStorageMb(paths.filesDir)
        LocalDshDetectionResult.NotInstalled(
            abi = paths.primaryAbi,
            abiSupported = paths.isAbiSupported,
            prootAssetsReady = paths.hasNativeProotAssets(),
            hasPartialRootfs = paths.rootfsReadyMarker.isFile || File(paths.rootfsDir, "bin/sh").exists(),
            hasNode = paths.nodeBinaryHostFile.isFile,
            freeStorageMb = freeMb,
        )
    }

    /** 探测 `127.0.0.1:port` 是否运行着 DSH Web 网关。 */
    internal fun probeExternalDsh(port: Int): GatewayHttpClient.HttpLegResult? {
        if (!isTcpOpen("127.0.0.1", port, timeoutMs = 250)) return null
        val url = "http://127.0.0.1:$port"
        val authority = "127.0.0.1:$port"
        val http = GatewayHttpClient(MemoryCookieJar(), hostHeader = authority)
        val res = runCatching { http.probeRoot(url, null, authority) }.getOrNull() ?: return null
        return when (res) {
            GatewayHttpClient.HttpLegResult.OK_WITH_COOKIE,
            GatewayHttpClient.HttpLegResult.NEEDS_TOKEN -> res
            else -> null
        }
    }

    internal fun isTcpOpen(host: String, port: Int, timeoutMs: Int = 300): Boolean = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), timeoutMs)
            true
        }
    }.getOrDefault(false)

    internal fun availableStorageMb(dir: File): Long = runCatching {
        val target = if (dir.exists()) dir else dir.parentFile ?: File("/")
        val stat = StatFs(target.absolutePath)
        stat.availableBytes / (1024L * 1024L)
    }.getOrDefault(0L)
}
