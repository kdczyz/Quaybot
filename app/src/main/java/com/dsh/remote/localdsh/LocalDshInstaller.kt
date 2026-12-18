package com.dsh.remote.localdsh

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.FileWriter
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * 本机 DSH 安装 / 增量更新阶段枚举（对应向导步骤进度展示）。
 */
enum class LocalDshInstallStep(val index: Int, val label: String) {
    CHECKING(0, "检测本机环境"),
    DOWNLOADING_ROOTFS(1, "下载 Linux 运行时"),
    EXTRACTING_ROOTFS(1, "解压 Linux 运行时"),
    DOWNLOADING_NODE(2, "下载 Node.js 24"),
    EXTRACTING_NODE(2, "安装 Node.js 24"),
    INSTALLING_DSH(3, "安装 @deepseek-ai/dsh"),
    INSTALLING_BOT_PLUGIN(4, "安装 dsh-quay-bot 插件"),
    VERIFYING(5, "校验并完成部署"),
}

data class LocalDshInstallProgress(
    val step: LocalDshInstallStep,
    val detail: String,
    /** 当前阶段进度 0f..1f；null 表示不确定进度条。 */
    val fraction: Float? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
)

data class LocalDshUpdateOutcome(
    val meta: LocalDshMeta,
    val source: LocalDshUpdateSource,
    val upgradedFrom: String,
)

/**
 * 本机 DSH 一键部署与无损增量更新引擎（方案 B 优先 + 方案 A 加速自动回退）。
 *
 * 部署策略：
 * - **优先方案 B（预构建分层整包直装）**：经大陆多镜像源 + GitHub Releases 拉取 `manifest.json`，
 *   下载 `base-<abi>.tar.gz` + `engine-<abi>.tar.gz`，强制 SHA-256 校验后由 Android 原生流式解压，
 *   彻底跳过手机端 669 次 npm 逐包校验；
 * - **自动回退方案 A（官方源加速安装）**：若整包尚未发布或镜像不可达，无缝自动切换清华 TUNA 并行下载
 *   Ubuntu Base + Node.js 24，并借助 PRoot 自适应 seccomp + 缓冲日志 + 高并发 npmmirror 完成安装。
 *
 * 升级策略（无损增量 + 失败自动回滚）：
 * - 绝不触碰 `/root/.dsh/`（会话、配置、凭据）与工作区目录；
 * - 仅下载引擎层增量包（校验 SHA-256 后备份旧引擎目录 → 解压替换 → `dsh --version` 自检）；
 * - 若新版自检失败或中途异常，立即将备份旧引擎原样回滚，确保升级永不变砖。
 */
object LocalDshInstaller {

    private const val TAG = "LocalDshInstaller"

    const val UBUNTU_BASE_VERSION = "24.04.5"
    const val NODE_VERSION = "v24.24.0"
    /** 与 DSH 桌面端内置版本一致，保证 profile 的 pnpm lockfile/配置语义兼容。 */
    const val PNPM_VERSION = "11.28.5"
    /** BOT 模式插件包名；本机部署完成后自动从 npm 安装最新版到 `web` profile。 */
    const val BOT_PLUGIN_PACKAGE = "dsh-quay-bot"
    const val BOT_PLUGIN_PROFILE = "web"

    private val pnpmMutex = Mutex()

    /**
     * 确保本机 PRoot 里存在 pnpm。
     *
     * `@deepseek-ai/dsh` 从 npm 直装时不带 pnpm，而 DSH 的 `pluginManager/installBundle`
     * 会在网关宿主机上执行 `pnpm add <spec>`。App 端「一键安装插件」（包括
     * `dsh-quay-bot` 自举安装）走的就是这条 RPC，因此缺 pnpm 时会得到
     * `spawn pnpm ENOENT`。这里用容器内自带的 npm 补装与 DSH 桌面端同版本的 pnpm；
     * 已存在时只做两次文件检查，不产生网络请求。
     */
    suspend fun ensurePnpm(context: Context, onLog: (String) -> Unit = {}): Result<Unit> =
        withContext(Dispatchers.IO) {
            ensurePnpm(LocalDshPaths.from(context.applicationContext), onLog)
        }

    internal suspend fun ensurePnpm(paths: LocalDshPaths, onLog: (String) -> Unit = {}): Result<Unit> =
        pnpmMutex.withLock {
            if (!LocalDshEnvironment.isManagedInstalled(paths)) {
                return@withLock Result.failure(IOException("手机本机尚未安装 DSH，请先执行一键部署"))
            }
            if (paths.pnpmBinHostFile.isFile && paths.pnpmEntryJsHostFile.isFile) {
                return@withLock Result.success(Unit)
            }
            var lastError = ""
            for ((idx, registry) in NPM_REGISTRIES.withIndex()) {
                currentCoroutineContext().ensureActive()
                val label = if (idx == 0) "国内 npm 镜像源" else "官方 npm 源"
                onLog("准备插件运行时：正在从 $label 安装 pnpm@$PNPM_VERSION…")
                val res = runGuestCommand(
                    paths = paths,
                    command = listOf(
                        "/usr/local/bin/node",
                        "/usr/local/lib/node_modules/npm/bin/npm-cli.js",
                        "install",
                        "-g",
                        "pnpm@$PNPM_VERSION",
                        "--registry=$registry",
                        "--no-audit",
                        "--no-fund",
                        "--prefer-offline",
                        "--maxsockets=32",
                        "--loglevel=warn",
                    ),
                    extraEnv = mapOf(
                        "npm_config_cache" to "/root/.npm",
                        "npm_config_fetch_retries" to "3",
                        "npm_config_fetch_retry_mintimeout" to "1500",
                        "npm_config_progress" to "false",
                    ),
                    onLog = onLog,
                )
                if (res.exitCode == 0 && paths.pnpmBinHostFile.isFile && paths.pnpmEntryJsHostFile.isFile) {
                    onLog("pnpm@$PNPM_VERSION 已就绪（$label）")
                    return@withLock Result.success(Unit)
                }
                lastError = "exit=${res.exitCode}: ${res.output.lines().takeLast(4).joinToString(" | ")}"
                onLog("使用 $label 安装 pnpm 失败：$lastError")
            }
            Result.failure<Unit>(IOException("安装本机插件运行时 pnpm 失败：$lastError"))
        }

    fun rootfsMirrorUrls(ubuntuArch: String): List<String> = listOf(
        "https://mirrors.tuna.tsinghua.edu.cn/ubuntu-cdimage/ubuntu-base/releases/24.04/release/ubuntu-base-$UBUNTU_BASE_VERSION-base-$ubuntuArch.tar.gz",
        "https://mirrors.ustc.edu.cn/ubuntu-cdimage/ubuntu-base/releases/24.04/release/ubuntu-base-$UBUNTU_BASE_VERSION-base-$ubuntuArch.tar.gz",
        "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-$UBUNTU_BASE_VERSION-base-$ubuntuArch.tar.gz",
    )

    fun nodeMirrorUrls(nodeArch: String): List<String> = listOf(
        "https://mirrors.tuna.tsinghua.edu.cn/nodejs-release/$NODE_VERSION/node-$NODE_VERSION-linux-$nodeArch.tar.gz",
        "https://registry.npmmirror.com/-/binary/node/$NODE_VERSION/node-$NODE_VERSION-linux-$nodeArch.tar.gz",
        "https://nodejs.org/dist/$NODE_VERSION/node-$NODE_VERSION-linux-$nodeArch.tar.gz",
    )

    private val NPM_REGISTRIES = listOf(
        "https://registry.npmmirror.com",
        "https://registry.npmjs.org",
    )

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /**
     * 执行一键部署（方案 B 整包优先，失败自动无缝回退加速版方案 A）。
     * 幂等：已完成的子步骤自动跳过，支持随时通过协程取消。
     */
    suspend fun install(
        context: Context,
        onProgress: (LocalDshInstallProgress) -> Unit,
        onLog: (String) -> Unit = {},
    ): LocalDshMeta = withContext(Dispatchers.IO) {
        val paths = LocalDshPaths.from(context)
        paths.ensureBaseDirectories()

        val logWriter = runCatching { BufferedWriter(FileWriter(paths.installLogFile, false)) }.getOrNull()
        var lastUiLogAt = 0L
        fun log(line: String, important: Boolean = true) {
            Log.i(TAG, line)
            runCatching {
                logWriter?.apply {
                    write(line)
                    newLine()
                    if (important) flush()
                }
            }
            val now = System.currentTimeMillis()
            if (important || now - lastUiLogAt >= 120L) {
                lastUiLogAt = now
                onLog(line)
            }
        }

        try {
            log("=== QuayBot 本机 DSH 部署日志 ===")
            onProgress(LocalDshInstallProgress(LocalDshInstallStep.CHECKING, "正在校验设备架构与运行环境…", 0.05f))
            if (!paths.isAbiSupported) {
                throw IOException("当前设备架构（${paths.primaryAbi.ifBlank { "unknown" }}）不支持本机 DSH，需要 64 位 Android 设备（arm64-v8a / x86_64）")
            }
            if (!paths.hasNativeProotAssets()) {
                throw IOException("未找到内置 PRoot 引擎库，请重新安装完整版 QuayBot APK")
            }
            val freeMb = LocalDshEnvironment.availableStorageMb(paths.filesDir)
            log("设备架构: ${paths.primaryAbi} (ubuntu=${paths.ubuntuArch}, node=${paths.nodeArch}), 可用空间: ${freeMb}MB")
            if (freeMb in 1 until 350L) {
                throw IOException("手机可用存储空间不足（剩余 ${freeMb}MB），建议至少保留 600MB 可用空间后再部署")
            }

            // ── 优先方案 B：预构建分层整包极速直装（大陆多镜像源 + SHA-256 校验）──
            val customMirror = LocalDshPrefs.getBundleMirrorBase(context)
            onProgress(LocalDshInstallProgress(LocalDshInstallStep.CHECKING, "正在连接大陆镜像源获取预构建整包…", 0.1f))
            val bundleMeta = tryInstallFromBundle(
                paths = paths,
                customMirror = customMirror,
                onProgress = onProgress,
                onLog = { log(it) },
            )
            val meta = if (bundleMeta != null) {
                bundleMeta
            } else {
                // ── 方案 B 不可达时无缝回退加速版方案 A（并行下载 + PRoot seccomp 加速 + 高并发 npm）──
                log("预构建整包暂不可用，自动切换为官方源高速安装（方案 A）…")
                installFromUpstreamFallback(
                    paths = paths,
                    onProgress = onProgress,
                    onLog = { line, imp -> log(line, imp) },
                )
            }

            // ── 部署收尾：自动安装 npm 最新版 dsh-quay-bot 插件到 web profile ──
            installBotPlugin(paths, onProgress) { log(it) }
            onProgress(
                LocalDshInstallProgress(
                    step = LocalDshInstallStep.VERIFYING,
                    detail = "本机 DSH 部署完成（v${meta.dshVersion}）",
                    fraction = 1f,
                ),
            )
            meta
        } finally {
            runCatching { logWriter?.flush(); logWriter?.close() }
        }
    }

    /**
     * 检查本机 DSH 是否有可用更新（优先查方案 B `manifest.json`，失败自动回退查 npmmirror）。
     */
    suspend fun checkUpdate(context: Context): Result<LocalDshUpdateCheckResult> = withContext(Dispatchers.IO) {
        runCatching {
            val paths = LocalDshPaths.from(context)
            val meta = LocalDshMeta.read(paths.metaFile)
            val currentVer = LocalDshEnvironment.readInstalledDshVersion(paths)
                .ifBlank { meta?.dshVersion.orEmpty() }
            val customMirror = LocalDshPrefs.getBundleMirrorBase(context)

            val manifest = LocalDshBundle.fetchManifest(customMirror)
            val abiAssets = manifest?.abis?.get(paths.primaryAbi)
            if (manifest != null && abiAssets != null && manifest.dshVersion.isNotBlank()) {
                val needsBase = meta != null &&
                    manifest.baseVersion.isNotBlank() &&
                    meta.baseVersion.isNotBlank() &&
                    meta.baseVersion != manifest.baseVersion
                val dlSize = if (needsBase && abiAssets.base.size > 0 && abiAssets.engine.size > 0) {
                    abiAssets.base.size + abiAssets.engine.size
                } else {
                    abiAssets.engine.size
                }
                return@runCatching LocalDshUpdateCheckResult(
                    currentVersion = currentVer,
                    latestVersion = manifest.dshVersion,
                    hasUpdate = LocalDshBundle.isNewerVersion(manifest.dshVersion, currentVer),
                    source = LocalDshUpdateSource.BUNDLE,
                    downloadSizeBytes = dlSize,
                    needsBaseUpdate = needsBase,
                    manifest = manifest,
                )
            }

            val npmLatest = LocalDshBundle.fetchUpstreamNpmLatestVersion()
                ?: throw IOException("无法获取上游最新版本，请检查网络连接")
            LocalDshUpdateCheckResult(
                currentVersion = currentVer,
                latestVersion = npmLatest,
                hasUpdate = LocalDshBundle.isNewerVersion(npmLatest, currentVer),
                source = LocalDshUpdateSource.NPM_FALLBACK,
                downloadSizeBytes = -1L,
                needsBaseUpdate = false,
                manifest = null,
            )
        }
    }

    /**
     * 无损增量更新本机 DSH 引擎，支持失败自动回滚：
     * - 绝不改动 `/root/.dsh/`（会话、模型配置、凭据）与工作区目录；
     * - 优先走方案 B 仅下载 `engine-<abi>.tar.gz` 增量包并校验 SHA-256；不可达时自动回退方案 A npm 升级；
     * - 先备份旧版 `@deepseek-ai/dsh` 目录再替换并自检 `dsh --version`，任何异常立即回滚恢复旧版。
     */
    suspend fun updateEngine(
        context: Context,
        onProgress: (LocalDshInstallProgress) -> Unit,
        onLog: (String) -> Unit = {},
    ): LocalDshUpdateOutcome = withContext(Dispatchers.IO) {
        val paths = LocalDshPaths.from(context)
        if (!LocalDshEnvironment.isManagedInstalled(paths)) {
            throw IOException("手机本机尚未安装 DSH，请先完成首次部署")
        }
        paths.ensureBaseDirectories()

        val oldMeta = LocalDshMeta.read(paths.metaFile) ?: LocalDshMeta()
        val oldVersion = LocalDshEnvironment.readInstalledDshVersion(paths).ifBlank { oldMeta.dshVersion }
        val customMirror = LocalDshPrefs.getBundleMirrorBase(context)

        fun log(msg: String) {
            Log.i(TAG, "[update] $msg")
            onLog(msg)
        }

        onProgress(LocalDshInstallProgress(LocalDshInstallStep.CHECKING, "正在检查预构建增量更新包…", 0.05f))
        val manifest = LocalDshBundle.fetchManifest(customMirror, onLog = ::log)
        val abiAssets = manifest?.abis?.get(paths.primaryAbi)

        // 准备待解压的方案 B 引擎增量包（先下完并校验 SHA-256，在确认完好之前不停止旧服务、不动旧文件！）
        var downloadedEngineArchive: File? = null
        var downloadedBaseArchive: File? = null
        var useBundle = false
        if (manifest != null && abiAssets != null) {
            try {
                val needsBase = oldMeta.baseVersion.isNotBlank() &&
                    manifest.baseVersion.isNotBlank() &&
                    oldMeta.baseVersion != manifest.baseVersion
                if (needsBase) {
                    val baseFile = File(paths.downloadCacheDir, abiAssets.base.file)
                    downloadWithMirrors(
                        urls = LocalDshBundle.candidateUrlsForAsset(abiAssets.base.file, customMirror),
                        dest = baseFile,
                        step = LocalDshInstallStep.DOWNLOADING_ROOTFS,
                        label = "基础运行时增量包 (${manifest.baseVersion})",
                        expectedSha256 = abiAssets.base.sha256,
                        onProgress = onProgress,
                        onLog = ::log,
                    )
                    downloadedBaseArchive = baseFile
                }
                val engineFile = File(paths.downloadCacheDir, abiAssets.engine.file)
                downloadWithMirrors(
                    urls = LocalDshBundle.candidateUrlsForAsset(abiAssets.engine.file, customMirror),
                    dest = engineFile,
                    step = LocalDshInstallStep.INSTALLING_DSH,
                    label = "DSH 引擎增量包 (v${manifest.dshVersion})",
                    expectedSha256 = abiAssets.engine.sha256,
                    onProgress = onProgress,
                    onLog = ::log,
                )
                downloadedEngineArchive = engineFile
                useBundle = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                downloadedBaseArchive?.delete()
                downloadedEngineArchive?.delete()
                throw e
            } catch (e: Exception) {
                downloadedBaseArchive?.delete()
                downloadedEngineArchive?.delete()
                log("整包增量下载失败（${e.message}），自动回退至官方 npm 源增量升级…")
            }
        } else {
            log("未发现预构建增量包，将通过官方 npm 镜像原地增量升级…")
        }

        // 停止旧服务，进入原子备份 → 替换 → 自检 → 失败自动回滚保护区
        onProgress(LocalDshInstallProgress(LocalDshInstallStep.VERIFYING, "正在停止旧服务并创建回滚快照…", 0.72f))
        LocalDshRuntime.stop(context)

        val dshPkgDir = File(paths.rootfsDir, "usr/local/lib/node_modules/@deepseek-ai/dsh")
        val dshBin = paths.dshBinHostFile
        val ts = System.currentTimeMillis()
        val backupPkgDir = File(paths.rootfsDir, "usr/local/lib/node_modules/@deepseek-ai/.dsh-backup-$ts")
        val backupBin = File(paths.stateDir, "dsh-bin-backup-$ts")
        var movedPkg = false
        var savedBinTarget: String? = null
        var backedUpBinFile = false

        try {
            // 1) 备份现有 DSH 引擎目录与入口（绝不触碰 /root/.dsh/ 与工作区）
            if (dshPkgDir.exists()) {
                if (!dshPkgDir.renameTo(backupPkgDir)) {
                    throw IOException("无法创建旧版本回滚备份目录")
                }
                movedPkg = true
            }
            savedBinTarget = readSymlinkTargetOrNull(dshBin)
            if (savedBinTarget != null) {
                runCatching { android.system.Os.remove(dshBin.absolutePath) }
            } else if (dshBin.isFile) {
                dshBin.copyTo(backupBin, overwrite = true)
                dshBin.delete()
                backedUpBinFile = true
            }

            // 2) 应用新版本
            if (useBundle && downloadedEngineArchive != null && manifest != null) {
                if (downloadedBaseArchive != null) {
                    onProgress(LocalDshInstallProgress(LocalDshInstallStep.EXTRACTING_ROOTFS, "正在更新基础运行时（保留个人数据）…", null))
                    TarGzExtractor.extract(downloadedBaseArchive, paths.rootfsDir, stripComponents = 0)
                    downloadedBaseArchive.delete()
                }
                onProgress(LocalDshInstallProgress(LocalDshInstallStep.INSTALLING_DSH, "正在无损解压新版 DSH 引擎…", null))
                val usrLocal = File(paths.rootfsDir, "usr/local").apply { mkdirs() }
                TarGzExtractor.extract(downloadedEngineArchive, usrLocal, stripComponents = 0)
                downloadedEngineArchive.delete()
                LocalDshProot.prepareContainerOverlay(paths)
            } else {
                LocalDshProot.prepareContainerOverlay(paths)
                installDshViaNpm(paths, onProgress) { line, _ -> log(line) }
            }

            // 3) 自检新引擎版本是否能正常启动执行
            onProgress(LocalDshInstallProgress(LocalDshInstallStep.VERIFYING, "正在自检新版 DSH 引擎…", 0.92f))
            val dshEntry = if (paths.dshBinHostFile.exists()) {
                "/usr/local/bin/dsh"
            } else {
                "/usr/local/lib/node_modules/@deepseek-ai/dsh/lib/bin.js"
            }
            val verCheck = runGuestCommand(
                paths = paths,
                command = listOf("/usr/local/bin/node", dshEntry, "--version"),
                onLog = { log(it) },
            )
            if (verCheck.exitCode != 0) {
                throw IOException("新版自检退出异常 (exit=${verCheck.exitCode}): ${verCheck.output.lines().takeLast(5).joinToString(" | ")}")
            }

            val newVersion = LocalDshEnvironment.readInstalledDshVersion(paths)
                .ifBlank { verCheck.output.trim().lines().lastOrNull().orEmpty() }
                .ifBlank { manifest?.dshVersion.orEmpty() }
            if (newVersion.isBlank()) {
                throw IOException("新版自检未返回有效版本号")
            }

            // 4) 自检通过：清理回滚备份并更新 meta.json
            if (movedPkg) backupPkgDir.deleteRecursively()
            if (backedUpBinFile) backupBin.delete()
            paths.dshReadyMarker.writeText(System.currentTimeMillis().toString())
            val nextMeta = oldMeta.copy(
                installedAt = System.currentTimeMillis(),
                dshVersion = newVersion,
                baseVersion = if (useBundle && manifest != null && manifest.baseVersion.isNotBlank()) manifest.baseVersion else oldMeta.baseVersion,
                nodeVersion = if (useBundle && manifest != null && manifest.nodeVersion.isNotBlank()) manifest.nodeVersion else oldMeta.nodeVersion,
                ubuntuVersion = if (useBundle && manifest != null && manifest.ubuntuVersion.isNotBlank()) manifest.ubuntuVersion else oldMeta.ubuntuVersion,
                installSource = if (useBundle) "bundle" else "npm",
            )
            LocalDshMeta.write(paths.metaFile, nextMeta)
            log("无损增量更新完成：v$oldVersion → v$newVersion（已保留全部会话与配置）")
            onProgress(LocalDshInstallProgress(LocalDshInstallStep.VERIFYING, "已无损更新至 v$newVersion", 1f))
            LocalDshUpdateOutcome(
                meta = nextMeta,
                source = if (useBundle) LocalDshUpdateSource.BUNDLE else LocalDshUpdateSource.NPM_FALLBACK,
                upgradedFrom = oldVersion,
            )
        } catch (e: Exception) {
            // ── 失败自动回滚保护：彻底恢复旧版本引擎，绝不变砖 ──
            log("更新失败（${e.message}），正在自动回滚至旧版本 v$oldVersion…")
            onProgress(LocalDshInstallProgress(LocalDshInstallStep.VERIFYING, "更新校验失败，正在自动回滚至旧版本 v$oldVersion…", null))
            runCatching {
                downloadedBaseArchive?.delete()
                downloadedEngineArchive?.delete()
                if (movedPkg && backupPkgDir.exists()) {
                    if (dshPkgDir.exists()) dshPkgDir.deleteRecursively()
                    backupPkgDir.renameTo(dshPkgDir)
                }
                if (savedBinTarget != null) {
                    runCatching { android.system.Os.remove(dshBin.absolutePath) }
                    runCatching { android.system.Os.symlink(savedBinTarget, dshBin.absolutePath) }
                } else if (backedUpBinFile && backupBin.isFile) {
                    backupBin.copyTo(dshBin, overwrite = true)
                    runCatching { android.system.Os.chmod(dshBin.absolutePath, 0x1ED) }
                    backupBin.delete()
                }
                LocalDshMeta.write(paths.metaFile, oldMeta)
            }
            if (e is kotlinx.coroutines.CancellationException) throw e
            throw IOException("更新失败已自动回滚至 v${oldVersion.ifBlank { "旧版" }}（数据完好）：${e.message}", e)
        }
    }

    /** 彻底清理本机 DSH 运行环境（会先停止托管进程）。 */
    suspend fun uninstall(context: Context) = withContext(Dispatchers.IO) {
        LocalDshRuntime.stop(context)
        val paths = LocalDshPaths.from(context)
        paths.baseDir.deleteRecursively()
        paths.downloadCacheDir.deleteRecursively()
        paths.prootTmpDir.deleteRecursively()
    }

    /**
     * 仅清除 `@deepseek-ai/dsh` 包与完成标记，保留已下载好的 Ubuntu RootFS 与 Node.js 24，
     * 供启动故障时快速原地修复重装（无需重下 ~90MB 基础包）。
     */
    suspend fun resetDshPackageOnly(context: Context) = withContext(Dispatchers.IO) {
        LocalDshRuntime.stop(context)
        val paths = LocalDshPaths.from(context)
        paths.dshReadyMarker.delete()
        paths.metaFile.delete()
        cleanPartialDshPackage(paths) {}
    }

    // ------------------------------------------------------------- 方案 B：分层整包直装

    private suspend fun tryInstallFromBundle(
        paths: LocalDshPaths,
        customMirror: String,
        onProgress: (LocalDshInstallProgress) -> Unit,
        onLog: (String) -> Unit,
    ): LocalDshMeta? {
        val manifest = LocalDshBundle.fetchManifest(customMirror, onLog = onLog) ?: return null
        val abiAssets = manifest.abis[paths.primaryAbi]
        if (abiAssets == null) {
            onLog("预构建整包清单不含当前架构 ${paths.primaryAbi}，将回退官方源安装")
            return null
        }

        val baseArchive = File(paths.downloadCacheDir, abiAssets.base.file)
        val engineArchive = File(paths.downloadCacheDir, abiAssets.engine.file)
        try {
            val needBase = !(paths.rootfsReadyMarker.isFile && paths.nodeReadyMarker.isFile && paths.nodeBinaryHostFile.isFile)
            if (needBase) {
                downloadWithMirrors(
                    urls = LocalDshBundle.candidateUrlsForAsset(abiAssets.base.file, customMirror),
                    dest = baseArchive,
                    step = LocalDshInstallStep.DOWNLOADING_ROOTFS,
                    label = "预构建基础层 (Ubuntu + Node 24)",
                    expectedSha256 = abiAssets.base.sha256,
                    onProgress = onProgress,
                    onLog = onLog,
                )
                onProgress(LocalDshInstallProgress(LocalDshInstallStep.EXTRACTING_ROOTFS, "正在原生流式解压基础运行时…", null))
                TarGzExtractor.extract(baseArchive, paths.rootfsDir, stripComponents = 0) { entries, written ->
                    onProgress(
                        LocalDshInstallProgress(
                            step = LocalDshInstallStep.EXTRACTING_ROOTFS,
                            detail = "正在解压基础运行时（已释放 $entries 项 · ${formatMb(written)}）…",
                            fraction = null,
                        ),
                    )
                }
                baseArchive.delete()
                paths.rootfsReadyMarker.writeText(manifest.ubuntuVersion.ifBlank { UBUNTU_BASE_VERSION })
                paths.nodeReadyMarker.writeText(manifest.nodeVersion.ifBlank { NODE_VERSION })
            } else {
                onLog("检测到基础运行时已就绪，跳过基础层下载")
                onProgress(LocalDshInstallProgress(LocalDshInstallStep.EXTRACTING_NODE, "基础运行时已就绪，直接拉取引擎层", 1f))
            }

            LocalDshProot.prepareContainerOverlay(paths)

            downloadWithMirrors(
                urls = LocalDshBundle.candidateUrlsForAsset(abiAssets.engine.file, customMirror),
                dest = engineArchive,
                step = LocalDshInstallStep.INSTALLING_DSH,
                label = "预构建 DSH 引擎 (v${manifest.dshVersion})",
                expectedSha256 = abiAssets.engine.sha256,
                onProgress = onProgress,
                onLog = onLog,
            )
            onProgress(LocalDshInstallProgress(LocalDshInstallStep.INSTALLING_DSH, "正在原生解压 DSH 引擎（跳过 npm 逐包校验）…", null))
            cleanPartialDshPackage(paths, onLog)
            val usrLocal = File(paths.rootfsDir, "usr/local").apply { mkdirs() }
            TarGzExtractor.extract(engineArchive, usrLocal, stripComponents = 0) { entries, written ->
                onProgress(
                    LocalDshInstallProgress(
                        step = LocalDshInstallStep.INSTALLING_DSH,
                        detail = "正在解压 DSH 引擎（已释放 $entries 项 · ${formatMb(written)}）…",
                        fraction = null,
                    ),
                )
            }
            engineArchive.delete()

            // 探测 PRoot seccomp 加速并校验 DSH 可执行
            onProgress(LocalDshInstallProgress(LocalDshInstallStep.INSTALLING_DSH, "正在检测加速模式并校验本机 DSH…", 0.92f))
            val seccompOk = LocalDshProot.isSeccompSupported(paths)
            onLog("PRoot seccomp 加速探针: ${if (seccompOk) "已启用（高速模式）" else "回退兼容模式"}")

            val dshEntry = if (paths.dshBinHostFile.exists()) {
                "/usr/local/bin/dsh"
            } else {
                "/usr/local/lib/node_modules/@deepseek-ai/dsh/lib/bin.js"
            }
            val verResult = runGuestCommand(
                paths = paths,
                command = listOf("/usr/local/bin/node", dshEntry, "--version"),
                onLog = onLog,
            )
            if (verResult.exitCode != 0) {
                throw IOException("整包自检失败 (exit=${verResult.exitCode})")
            }

            paths.dshReadyMarker.writeText(System.currentTimeMillis().toString())
            val installedDshVersion = LocalDshEnvironment.readInstalledDshVersion(paths)
                .ifBlank { manifest.dshVersion }
            val meta = LocalDshMeta(
                installedAt = System.currentTimeMillis(),
                abi = paths.primaryAbi,
                ubuntuVersion = manifest.ubuntuVersion.ifBlank { UBUNTU_BASE_VERSION },
                nodeVersion = manifest.nodeVersion.ifBlank { NODE_VERSION },
                dshVersion = installedDshVersion,
                preferredPort = LocalDshMeta.DEFAULT_LOCAL_DSH_PORT,
                baseVersion = manifest.baseVersion,
                installSource = "bundle",
            )
            LocalDshMeta.write(paths.metaFile, meta)
            onLog("预构建整包部署完成：dsh=v$installedDshVersion, node=${meta.nodeVersion}")
            return meta
        } catch (e: kotlinx.coroutines.CancellationException) {
            baseArchive.delete()
            engineArchive.delete()
            throw e
        } catch (e: Exception) {
            baseArchive.delete()
            engineArchive.delete()
            onLog("预构建整包部署异常（${e.message}），将自动回退官方源安装（方案 A）")
            return null
        }
    }

    // ------------------------------------------------------------- 方案 A：官方源加速回退安装

    private suspend fun installFromUpstreamFallback(
        paths: LocalDshPaths,
        onProgress: (LocalDshInstallProgress) -> Unit,
        onLog: (String, Boolean) -> Unit,
    ): LocalDshMeta {
        val hasRootfs = paths.rootfsReadyMarker.isFile &&
            (File(paths.rootfsDir, "bin/sh").exists() || File(paths.rootfsDir, "usr/bin/sh").exists())
        val hasNode = paths.nodeReadyMarker.isFile && paths.nodeBinaryHostFile.isFile

        val rootfsArchive = File(paths.downloadCacheDir, "ubuntu-base-$UBUNTU_BASE_VERSION-${paths.ubuntuArch}.tar.gz")
        val nodeArchive = File(paths.downloadCacheDir, "node-$NODE_VERSION-linux-${paths.nodeArch}.tar.gz")

        // 并行下载 Ubuntu Base (28.5MB) 与 Node.js 24 (55.5MB)，大幅缩短准备等待
        if (!hasRootfs && !hasNode) {
            coroutineScope {
                var rootfsBytes = 0L
                var rootfsTotal = 30L * 1024 * 1024
                var nodeBytes = 0L
                var nodeTotal = 58L * 1024 * 1024
                val progressLock = Any()
                fun emitCombined() {
                    synchronized(progressLock) {
                        val done = rootfsBytes + nodeBytes
                        val total = (rootfsTotal + nodeTotal).coerceAtLeast(1L)
                        val frac = (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        onProgress(
                            LocalDshInstallProgress(
                                step = LocalDshInstallStep.DOWNLOADING_ROOTFS,
                                detail = "正在并行下载 Linux 运行时与 Node.js 24（${formatMb(done)} / ${formatMb(total)}）…",
                                fraction = frac,
                                downloadedBytes = done,
                                totalBytes = total,
                            ),
                        )
                    }
                }
                val d1 = async(Dispatchers.IO) {
                    downloadWithMirrors(
                        urls = rootfsMirrorUrls(paths.ubuntuArch),
                        dest = rootfsArchive,
                        step = LocalDshInstallStep.DOWNLOADING_ROOTFS,
                        label = "Ubuntu $UBUNTU_BASE_VERSION",
                        onProgress = { p ->
                            synchronized(progressLock) {
                                rootfsBytes = p.downloadedBytes
                                if (p.totalBytes > 0) rootfsTotal = p.totalBytes
                            }
                            emitCombined()
                        },
                        onLog = { onLog(it, true) },
                    )
                }
                val d2 = async(Dispatchers.IO) {
                    downloadWithMirrors(
                        urls = nodeMirrorUrls(paths.nodeArch),
                        dest = nodeArchive,
                        step = LocalDshInstallStep.DOWNLOADING_NODE,
                        label = "Node.js $NODE_VERSION",
                        onProgress = { p ->
                            synchronized(progressLock) {
                                nodeBytes = p.downloadedBytes
                                if (p.totalBytes > 0) nodeTotal = p.totalBytes
                            }
                            emitCombined()
                        },
                        onLog = { onLog(it, true) },
                    )
                }
                d1.await()
                d2.await()
            }
        } else {
            if (!hasRootfs) {
                downloadWithMirrors(
                    urls = rootfsMirrorUrls(paths.ubuntuArch),
                    dest = rootfsArchive,
                    step = LocalDshInstallStep.DOWNLOADING_ROOTFS,
                    label = "Linux 运行时 (Ubuntu $UBUNTU_BASE_VERSION)",
                    onProgress = onProgress,
                    onLog = { onLog(it, true) },
                )
            }
            if (!hasNode) {
                downloadWithMirrors(
                    urls = nodeMirrorUrls(paths.nodeArch),
                    dest = nodeArchive,
                    step = LocalDshInstallStep.DOWNLOADING_NODE,
                    label = "Node.js $NODE_VERSION",
                    onProgress = onProgress,
                    onLog = { onLog(it, true) },
                )
            }
        }

        if (hasRootfs) {
            onLog("检测到 Linux 运行时已就绪，跳过解压", true)
        } else {
            onProgress(LocalDshInstallProgress(LocalDshInstallStep.EXTRACTING_ROOTFS, "正在解压 Linux 运行时…", null))
            TarGzExtractor.extract(rootfsArchive, paths.rootfsDir, stripComponents = 0) { entries, written ->
                onProgress(
                    LocalDshInstallProgress(
                        step = LocalDshInstallStep.EXTRACTING_ROOTFS,
                        detail = "正在解压 Linux 运行时（已释放 $entries 项 · ${formatMb(written)}）…",
                        fraction = null,
                    ),
                )
            }
            rootfsArchive.delete()
            paths.rootfsReadyMarker.writeText(UBUNTU_BASE_VERSION)
            onLog("Ubuntu $UBUNTU_BASE_VERSION RootFS 解压完成", true)
        }

        LocalDshProot.prepareContainerOverlay(paths)
        val seccompOk = LocalDshProot.isSeccompSupported(paths)
        onLog("PRoot seccomp 加速探针: ${if (seccompOk) "已启用（6.8x 提速）" else "回退兼容模式"}", true)

        if (hasNode) {
            onLog("检测到 Node.js ($NODE_VERSION) 已就绪，跳过安装", true)
        } else {
            val usrLocal = File(paths.rootfsDir, "usr/local").apply { mkdirs() }
            onProgress(LocalDshInstallProgress(LocalDshInstallStep.EXTRACTING_NODE, "正在解压并安装 Node.js $NODE_VERSION…", null))
            TarGzExtractor.extract(nodeArchive, usrLocal, stripComponents = 1) { entries, written ->
                onProgress(
                    LocalDshInstallProgress(
                        step = LocalDshInstallStep.EXTRACTING_NODE,
                        detail = "正在安装 Node.js $NODE_VERSION（已释放 $entries 项 · ${formatMb(written)}）…",
                        fraction = null,
                    ),
                )
            }
            nodeArchive.delete()
            val nodeVer = runGuestCommand(
                paths = paths,
                command = listOf("/usr/local/bin/node", "--version"),
                onLog = { onLog(it, true) },
            ).output.trim().lines().lastOrNull().orEmpty()
            if (!nodeVer.startsWith("v24.") && !nodeVer.startsWith("v25.") && !nodeVer.startsWith("v26.")) {
                throw IOException("Node.js 容器自检失败（输出：$nodeVer）")
            }
            paths.nodeReadyMarker.writeText(nodeVer)
            onLog("Node.js 容器自检通过: $nodeVer", true)
        }

        val hasDsh = paths.dshReadyMarker.isFile && (paths.dshBinHostFile.exists() || paths.dshEntryJsHostFile.isFile)
        if (hasDsh) {
            onLog("检测到 @deepseek-ai/dsh 已安装，跳过 npm 安装", true)
            onProgress(LocalDshInstallProgress(LocalDshInstallStep.INSTALLING_DSH, "@deepseek-ai/dsh 已就绪", 1f))
        } else {
            cleanPartialDshPackage(paths) { onLog(it, true) }
            installDshViaNpm(paths, onProgress, onLog)
            paths.dshReadyMarker.writeText(System.currentTimeMillis().toString())
        }

        onProgress(LocalDshInstallProgress(LocalDshInstallStep.INSTALLING_DSH, "正在校验本机 DSH 版本…", 0.92f))
        val dshEntry = if (paths.dshBinHostFile.exists()) "/usr/local/bin/dsh" else "/usr/local/lib/node_modules/@deepseek-ai/dsh/lib/bin.js"
        val verResult = runGuestCommand(
            paths = paths,
            command = listOf("/usr/local/bin/node", dshEntry, "--version"),
            onLog = { onLog(it, true) },
        )
        val installedDshVersion = LocalDshEnvironment.readInstalledDshVersion(paths)
            .ifBlank { verResult.output.trim().lines().lastOrNull().orEmpty() }
            .ifBlank { "latest" }
        val installedNodeVersion = runCatching { paths.nodeReadyMarker.readText().trim() }
            .getOrDefault(NODE_VERSION)
            .ifBlank { NODE_VERSION }

        val meta = LocalDshMeta(
            installedAt = System.currentTimeMillis(),
            abi = paths.primaryAbi,
            ubuntuVersion = UBUNTU_BASE_VERSION,
            nodeVersion = installedNodeVersion,
            dshVersion = installedDshVersion,
            preferredPort = LocalDshMeta.DEFAULT_LOCAL_DSH_PORT,
            baseVersion = "ubuntu$UBUNTU_BASE_VERSION-$installedNodeVersion",
            installSource = "npm",
        )
        LocalDshMeta.write(paths.metaFile, meta)
        onLog("本机 DSH 部署完成：dsh=$installedDshVersion, node=$installedNodeVersion", true)
        return meta
    }

    private fun cleanPartialDshPackage(paths: LocalDshPaths, onLog: (String) -> Unit) {
        val pkgDir = File(paths.rootfsDir, "usr/local/lib/node_modules/@deepseek-ai/dsh")
        if (pkgDir.exists()) {
            onLog("清理不完整的 @deepseek-ai/dsh 残留目录…")
            pkgDir.deleteRecursively()
        }
        val binFile = paths.dshBinHostFile
        runCatching { android.system.Os.remove(binFile.absolutePath) }.onFailure { binFile.delete() }
    }

    /**
     * 安装 npm 最新版 `dsh-quay-bot` 插件到本机 DSH 的 `web` profile。
     *
     * 先从 npm 解析 `latest` 标签得到最新版本号，再走 DSH 官方插件命令
     * `dsh plugin --profile web add dsh-quay-bot@<version>`：
     * pnpm 会在 profile 目录内安装并写入依赖与 `dsh.profile.bundles`。
     * 先补齐插件运行时 pnpm；国内镜像失败自动回退官方 npm 源。
     * 插件安装失败不阻断本机 DSH 启动，日志会保留原因，之后仍可在 BOT 页一键补装。
     */
    private suspend fun installBotPlugin(
        paths: LocalDshPaths,
        onProgress: (LocalDshInstallProgress) -> Unit,
        onLog: (String) -> Unit,
    ) {
        onProgress(
            LocalDshInstallProgress(
                step = LocalDshInstallStep.INSTALLING_BOT_PLUGIN,
                detail = "正在准备插件运行时 pnpm…",
                fraction = null,
            ),
        )
        val pnpmResult = ensurePnpm(paths, onLog)
        if (pnpmResult.isFailure) {
            onLog("dsh-quay-bot 插件安装跳过：${pnpmResult.exceptionOrNull()?.message ?: "pnpm 未就绪"}")
            return
        }

        val dshEntry = if (paths.dshBinHostFile.exists()) {
            "/usr/local/bin/dsh"
        } else {
            "/usr/local/lib/node_modules/@deepseek-ai/dsh/lib/bin.js"
        }
        // 先从官方 npm 解析 latest 标签对应版本，再安装该精确版本：
        // 国内镜像即使同步滞后也不会把“最新版”解析成旧版本，失败时回退 @latest。
        val latestVersion = fetchLatestBotPluginVersion()
        val installSpec = if (latestVersion != null) {
            onLog("已解析 npm 最新版 $BOT_PLUGIN_PACKAGE：v$latestVersion")
            "$BOT_PLUGIN_PACKAGE@$latestVersion"
        } else {
            onLog("未能预先查询 npm 最新版本号，按 $BOT_PLUGIN_PACKAGE@latest 安装")
            "$BOT_PLUGIN_PACKAGE@latest"
        }
        var lastError = ""
        for ((idx, registry) in NPM_REGISTRIES.withIndex()) {
            currentCoroutineContext().ensureActive()
            val label = if (idx == 0) "国内 npm 镜像源" else "官方 npm 源"
            onProgress(
                LocalDshInstallProgress(
                    step = LocalDshInstallStep.INSTALLING_BOT_PLUGIN,
                    detail = "正在从 $label 下载并安装 $BOT_PLUGIN_PACKAGE 最新版…",
                    fraction = null,
                ),
            )
            onLog("开始执行 dsh plugin --profile $BOT_PLUGIN_PROFILE add $installSpec（$label）…")
            var lastUiProgressAt = 0L
            val res = runGuestCommand(
                paths = paths,
                command = buildBotPluginInstallCommand(dshEntry, registry, installSpec),
                extraEnv = mapOf(
                    "npm_config_cache" to "/root/.npm",
                    "npm_config_fetch_retries" to "3",
                    "npm_config_fetch_retry_mintimeout" to "1500",
                    "npm_config_progress" to "false",
                ),
                onLog = { line ->
                    onLog(line)
                    val trimmed = line.trim()
                    val now = System.currentTimeMillis()
                    if (trimmed.isNotEmpty() && now - lastUiProgressAt >= 400L) {
                        lastUiProgressAt = now
                        onProgress(
                            LocalDshInstallProgress(
                                step = LocalDshInstallStep.INSTALLING_BOT_PLUGIN,
                                detail = trimmed.take(72),
                                fraction = null,
                            ),
                        )
                    }
                },
            )
            val installedVersion = readInstalledBotPluginVersion(paths)
            if (res.exitCode == 0 && installedVersion != null) {
                onLog("$BOT_PLUGIN_PACKAGE 插件安装成功：v$installedVersion（$label）")
                onProgress(
                    LocalDshInstallProgress(
                        step = LocalDshInstallStep.INSTALLING_BOT_PLUGIN,
                        detail = "$BOT_PLUGIN_PACKAGE 插件已安装（v$installedVersion）",
                        fraction = 1f,
                    ),
                )
                return
            }
            lastError = "exit=${res.exitCode}: ${res.output.lines().takeLast(6).joinToString(" | ")}"
            onLog("使用 $label 安装 $BOT_PLUGIN_PACKAGE 失败：$lastError")
        }
        onLog("$BOT_PLUGIN_PACKAGE 插件安装失败（不影响本机 DSH 启动）：$lastError")
    }

    private fun fetchLatestBotPluginVersion(): String? {
        val endpoints = listOf(
            "https://registry.npmjs.org/$BOT_PLUGIN_PACKAGE/latest",
            "https://registry.npmmirror.com/$BOT_PLUGIN_PACKAGE/latest",
        )
        for (url in endpoints) {
            runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "QuayBot-Android/LocalDSH")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty()
                    val ver = Regex(""""version"\s*:\s*"([^"]+)"""").find(body)?.groupValues?.getOrNull(1)?.trim()
                    if (!ver.isNullOrBlank()) return ver
                }
            }
        }
        return null
    }

    internal fun buildBotPluginInstallCommand(
        dshEntry: String,
        registry: String,
        packageSpec: String = "$BOT_PLUGIN_PACKAGE@latest",
    ): List<String> = listOf(
        "/usr/local/bin/node",
        dshEntry,
        "plugin",
        "--profile",
        BOT_PLUGIN_PROFILE,
        "add",
        packageSpec,
        "--registry=$registry",
    )

    /** 读取 `web` profile 中已安装的 dsh-quay-bot 版本号；未安装返回 null。 */
    internal fun readInstalledBotPluginVersion(paths: LocalDshPaths): String? = runCatching {
        val pkg = paths.botPluginPackageJsonHostFile
        if (!pkg.isFile) return null
        Regex(""""version"\s*:\s*"([^"]+)"""").find(pkg.readText())
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun readSymlinkTargetOrNull(file: File): String? = runCatching {
        val st = android.system.Os.lstat(file.absolutePath)
        if ((st.st_mode and 0xF000) == 0xA000) android.system.Os.readlink(file.absolutePath) else null
    }.getOrNull()

    private suspend fun installDshViaNpm(
        paths: LocalDshPaths,
        onProgress: (LocalDshInstallProgress) -> Unit,
        onLog: (String, Boolean) -> Unit,
    ) {
        var lastError = ""
        for ((idx, registry) in NPM_REGISTRIES.withIndex()) {
            currentCoroutineContext().ensureActive()
            val label = if (idx == 0) "国内 npm 镜像源" else "官方 npm 源"
            onProgress(
                LocalDshInstallProgress(
                    step = LocalDshInstallStep.INSTALLING_DSH,
                    detail = "正在从 $label 高速安装 @deepseek-ai/dsh…",
                    fraction = null,
                ),
            )
            onLog("开始执行 npm install -g @deepseek-ai/dsh --registry=$registry（已启用高并发与低噪日志）", true)
            var lastUiProgressAt = 0L
            val res = runGuestCommand(
                paths = paths,
                command = listOf(
                    "/usr/local/bin/node",
                    "/usr/local/lib/node_modules/npm/bin/npm-cli.js",
                    "install",
                    "-g",
                    "@deepseek-ai/dsh@latest",
                    "--registry=$registry",
                    "--no-audit",
                    "--no-fund",
                    "--prefer-offline",
                    "--maxsockets=32",
                    "--loglevel=warn",
                ),
                extraEnv = mapOf(
                    "npm_config_cache" to "/root/.npm",
                    "npm_config_fetch_retries" to "3",
                    "npm_config_fetch_retry_mintimeout" to "1500",
                    "npm_config_progress" to "false",
                ),
                onLog = { line ->
                    val trimmed = line.trim()
                    val isImportant = trimmed.startsWith("added ") || trimmed.contains("ERR!") || trimmed.startsWith("npm error")
                    onLog(line, isImportant)
                    val now = System.currentTimeMillis()
                    if (trimmed.isNotEmpty() && (isImportant || now - lastUiProgressAt >= 400L)) {
                        lastUiProgressAt = now
                        onProgress(
                            LocalDshInstallProgress(
                                step = LocalDshInstallStep.INSTALLING_DSH,
                                detail = trimmed.take(72),
                                fraction = null,
                            ),
                        )
                    }
                },
            )
            if (res.exitCode == 0 && (paths.dshBinHostFile.exists() || paths.dshEntryJsHostFile.isFile)) {
                File(paths.homeDir, ".npm").deleteRecursively()
                onLog("@deepseek-ai/dsh 安装成功（$label）", true)
                return
            }
            lastError = "exit=${res.exitCode}: ${res.output.lines().takeLast(6).joinToString(" | ")}"
            onLog("使用 $label 安装失败：$lastError", true)
        }
        throw IOException("安装 @deepseek-ai/dsh 失败：$lastError")
    }

    private suspend fun downloadWithMirrors(
        urls: List<String>,
        dest: File,
        step: LocalDshInstallStep,
        label: String,
        expectedSha256: String = "",
        onProgress: (LocalDshInstallProgress) -> Unit,
        onLog: (String) -> Unit,
    ) {
        dest.parentFile?.mkdirs()
        val tmpFile = File(dest.parentFile, "${dest.name}.part")
        var lastException: Exception? = null
        for ((idx, url) in urls.withIndex()) {
            currentCoroutineContext().ensureActive()
            val mirrorTag = if (idx == 0) "镜像源" else "备用源 ${idx + 1}"
            onLog("尝试下载 $label ($mirrorTag): $url")
            onProgress(LocalDshInstallProgress(step, "正在连接 $mirrorTag 下载 $label…", 0f))
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "QuayBot-Android/LocalDSH")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("HTTP ${resp.code} (${resp.message})")
                    }
                    val body = resp.body ?: throw IOException("空响应体")
                    val total = body.contentLength()
                    var downloaded = 0L
                    var lastEmitAt = 0L
                    val buf = ByteArray(64 * 1024)
                    FileOutputStream(tmpFile).use { fos ->
                        body.byteStream().use { ins ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = ins.read(buf)
                                if (n <= 0) break
                                fos.write(buf, 0, n)
                                downloaded += n
                                val now = System.currentTimeMillis()
                                if (now - lastEmitAt >= 150L || (total > 0 && downloaded >= total)) {
                                    lastEmitAt = now
                                    val frac = if (total > 0) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                                    val sizeText = if (total > 0) {
                                        "${formatMb(downloaded)} / ${formatMb(total)}"
                                    } else {
                                        formatMb(downloaded)
                                    }
                                    onProgress(
                                        LocalDshInstallProgress(
                                            step = step,
                                            detail = "正在下载 $label（$sizeText）…",
                                            fraction = frac,
                                            downloadedBytes = downloaded,
                                            totalBytes = total,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                    if (total > 0 && downloaded < total) {
                        throw IOException("下载不完整：$downloaded / $total bytes")
                    }
                }
                if (expectedSha256.isNotBlank()) {
                    onProgress(LocalDshInstallProgress(step, "正在校验 $label 完整性（SHA-256）…", 1f))
                    if (!LocalDshBundle.verifySha256(tmpFile, expectedSha256)) {
                        throw IOException("SHA-256 校验不匹配，已丢弃并切换下一个源")
                    }
                    onLog("SHA-256 校验通过: ${dest.name}")
                }
                if (dest.exists()) dest.delete()
                if (!tmpFile.renameTo(dest)) {
                    tmpFile.copyTo(dest, overwrite = true)
                    tmpFile.delete()
                }
                onLog("下载完成: ${dest.name} (${formatMb(dest.length())})")
                return
            } catch (e: kotlinx.coroutines.CancellationException) {
                tmpFile.delete()
                throw e
            } catch (e: Exception) {
                tmpFile.delete()
                lastException = e
                onLog("$mirrorTag 下载失败：${e.message}")
            }
        }
        throw IOException("下载 $label 失败：${lastException?.message ?: "全部镜像源均不可用"}", lastException)
    }

    private data class CommandResult(val exitCode: Int, val output: String)

    private suspend fun runGuestCommand(
        paths: LocalDshPaths,
        command: List<String>,
        extraEnv: Map<String, String> = emptyMap(),
        onLog: (String) -> Unit,
    ): CommandResult {
        val pb = LocalDshProot.buildProcess(
            paths = paths,
            commandInGuest = command,
            workingDirInGuest = "/root",
            extraGuestEnv = extraEnv,
        )
        val proc = pb.start()
        val lines = mutableListOf<String>()
        try {
            BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    lines += line
                    if (lines.size > 400) lines.removeAt(0)
                    onLog(line)
                }
            }
            val code = proc.waitFor()
            return CommandResult(code, lines.joinToString("\n"))
        } catch (e: kotlinx.coroutines.CancellationException) {
            runCatching { proc.destroyForcibly() }
            throw e
        }
    }

    internal fun formatMb(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return String.format(java.util.Locale.US, "%.1f MB", mb)
    }
}
