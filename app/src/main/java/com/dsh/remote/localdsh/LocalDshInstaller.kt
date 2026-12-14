package com.dsh.remote.localdsh

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * 本机 DSH 安装阶段枚举（严格对应向导步骤进度展示）。
 */
enum class LocalDshInstallStep(val index: Int, val label: String) {
    CHECKING(0, "检测本机环境"),
    DOWNLOADING_ROOTFS(1, "下载 Linux 运行时"),
    EXTRACTING_ROOTFS(1, "解压 Linux 运行时"),
    DOWNLOADING_NODE(2, "下载 Node.js 24"),
    EXTRACTING_NODE(2, "安装 Node.js 24"),
    INSTALLING_DSH(3, "安装 @deepseek-ai/dsh"),
    VERIFYING(4, "校验并完成部署"),
}

data class LocalDshInstallProgress(
    val step: LocalDshInstallStep,
    val detail: String,
    /** 当前阶段进度 0f..1f；null 表示不确定进度条。 */
    val fraction: Float? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
)

/**
 * 本机 DSH 一键下载部署器：
 * 1. 检查架构与 PRoot 原生库；
 * 2. 下载并流式解压 Ubuntu 24.04.5 Base RootFS（~30 MB，已就绪则幂等跳过）；
 * 3. 配置容器 `/etc/resolv.conf`、`/etc/hosts` 与 `/proc` 兼容层；
 * 4. 下载并解压官方 Node.js v24 LTS 到 `/usr/local/`（~58 MB，已就绪则幂等跳过）；
 * 5. 在 PRoot 容器内通过 npm 安装 `@deepseek-ai/dsh`（优先国内 npmmirror，失败自动回退官方 npmjs）；
 * 6. 校验 `dsh --version` 并写入 `meta.json`。
 */
object LocalDshInstaller {

    private const val TAG = "LocalDshInstaller"

    const val UBUNTU_BASE_VERSION = "24.04.5"
    const val NODE_VERSION = "v24.24.0"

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
     * 执行一键部署。幂等：已完成的子步骤自动跳过，支持随时通过协程取消。
     */
    suspend fun install(
        context: Context,
        onProgress: (LocalDshInstallProgress) -> Unit,
        onLog: (String) -> Unit = {},
    ): LocalDshMeta = withContext(Dispatchers.IO) {
        val paths = LocalDshPaths.from(context)
        paths.ensureBaseDirectories()

        fun log(line: String) {
            Log.i(TAG, line)
            runCatching { paths.installLogFile.appendText("$line\n") }
            onLog(line)
        }

        // 清空本次安装日志头
        runCatching { paths.installLogFile.writeText("=== QuayBot 本机 DSH 部署日志 ===\n") }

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

        // 步骤 1：下载并解压 Ubuntu 24.04 RootFS
        val hasRootfs = paths.rootfsReadyMarker.isFile &&
            (File(paths.rootfsDir, "bin/sh").exists() || File(paths.rootfsDir, "usr/bin/sh").exists())
        if (hasRootfs) {
            log("检测到 Linux 运行时已就绪，跳过下载")
            onProgress(LocalDshInstallProgress(LocalDshInstallStep.EXTRACTING_ROOTFS, "Linux 运行时已就绪，跳过下载", 1f))
        } else {
            val archive = File(paths.downloadCacheDir, "ubuntu-base-$UBUNTU_BASE_VERSION-${paths.ubuntuArch}.tar.gz")
            downloadWithMirrors(
                urls = rootfsMirrorUrls(paths.ubuntuArch),
                dest = archive,
                step = LocalDshInstallStep.DOWNLOADING_ROOTFS,
                label = "Linux 运行时 (Ubuntu $UBUNTU_BASE_VERSION)",
                onProgress = onProgress,
                onLog = ::log,
            )
            onProgress(LocalDshInstallProgress(LocalDshInstallStep.EXTRACTING_ROOTFS, "正在解压 Linux 运行时…", null))
            log("正在解压 ${archive.name} → ${paths.rootfsDir.absolutePath}")
            TarGzExtractor.extract(
                archiveFile = archive,
                destDir = paths.rootfsDir,
                stripComponents = 0,
            ) { entries, written ->
                onProgress(
                    LocalDshInstallProgress(
                        step = LocalDshInstallStep.EXTRACTING_ROOTFS,
                        detail = "正在解压 Linux 运行时（已释放 $entries 项 · ${formatMb(written)}）…",
                        fraction = null,
                    ),
                )
            }
            archive.delete()
            paths.rootfsReadyMarker.writeText(UBUNTU_BASE_VERSION)
            log("Ubuntu $UBUNTU_BASE_VERSION RootFS 解压完成")
        }

        // 配置容器 /etc/resolv.conf、/etc/hosts、工作目录与 /proc 兼容层
        LocalDshProot.prepareContainerOverlay(paths)

        // 步骤 2：下载并安装 Node.js 24 LTS
        val hasNode = paths.nodeReadyMarker.isFile && paths.nodeBinaryHostFile.isFile
        if (hasNode) {
            log("检测到 Node.js ($NODE_VERSION) 已就绪，跳过下载")
            onProgress(LocalDshInstallProgress(LocalDshInstallStep.EXTRACTING_NODE, "Node.js 24 已就绪，跳过下载", 1f))
        } else {
            val archive = File(paths.downloadCacheDir, "node-$NODE_VERSION-linux-${paths.nodeArch}.tar.gz")
            downloadWithMirrors(
                urls = nodeMirrorUrls(paths.nodeArch),
                dest = archive,
                step = LocalDshInstallStep.DOWNLOADING_NODE,
                label = "Node.js $NODE_VERSION",
                onProgress = onProgress,
                onLog = ::log,
            )
            val usrLocal = File(paths.rootfsDir, "usr/local").apply { mkdirs() }
            onProgress(LocalDshInstallProgress(LocalDshInstallStep.EXTRACTING_NODE, "正在解压并安装 Node.js $NODE_VERSION…", null))
            log("正在解压 ${archive.name} → /usr/local")
            TarGzExtractor.extract(
                archiveFile = archive,
                destDir = usrLocal,
                stripComponents = 1,
            ) { entries, written ->
                onProgress(
                    LocalDshInstallProgress(
                        step = LocalDshInstallStep.EXTRACTING_NODE,
                        detail = "正在安装 Node.js $NODE_VERSION（已释放 $entries 项 · ${formatMb(written)}）…",
                        fraction = null,
                    ),
                )
            }
            archive.delete()
            // 校验容器内 Node.js 可执行
            val nodeVer = runGuestCommand(
                paths = paths,
                command = listOf("/usr/local/bin/node", "--version"),
                onLog = ::log,
            ).output.trim().lines().lastOrNull().orEmpty()
            if (!nodeVer.startsWith("v24.") && !nodeVer.startsWith("v25.") && !nodeVer.startsWith("v26.")) {
                throw IOException("Node.js 容器自检失败（输出：$nodeVer）")
            }
            paths.nodeReadyMarker.writeText(nodeVer)
            log("Node.js 容器自检通过: $nodeVer")
        }

        // 步骤 3：安装 @deepseek-ai/dsh
        val hasDsh = paths.dshReadyMarker.isFile && (paths.dshBinHostFile.exists() || paths.dshEntryJsHostFile.isFile)
        if (hasDsh) {
            log("检测到 @deepseek-ai/dsh 已安装，跳过 npm 安装")
            onProgress(LocalDshInstallProgress(LocalDshInstallStep.INSTALLING_DSH, "@deepseek-ai/dsh 已就绪", 1f))
        } else {
            // 若上次 npm install 中途中断/失败留下半成品目录，先清理再干净重装，避免缺失子依赖
            cleanPartialDshPackage(paths, ::log)
            installDshViaNpm(paths, onProgress, ::log)
            paths.dshReadyMarker.writeText(System.currentTimeMillis().toString())
        }

        // 步骤 4：最终校验
        onProgress(LocalDshInstallProgress(LocalDshInstallStep.VERIFYING, "正在校验本机 DSH 版本…", 0.9f))
        val dshEntry = if (paths.dshBinHostFile.exists()) "/usr/local/bin/dsh" else "/usr/local/lib/node_modules/@deepseek-ai/dsh/lib/bin.js"
        val verResult = runGuestCommand(
            paths = paths,
            command = listOf("/usr/local/bin/node", dshEntry, "--version"),
            onLog = ::log,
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
        )
        LocalDshMeta.write(paths.metaFile, meta)
        log("本机 DSH 部署完成：dsh=$installedDshVersion, node=$installedNodeVersion")
        onProgress(LocalDshInstallProgress(LocalDshInstallStep.VERIFYING, "本机 DSH 部署完成（v$installedDshVersion）", 1f))
        meta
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

    private fun cleanPartialDshPackage(paths: LocalDshPaths, onLog: (String) -> Unit) {
        val pkgDir = File(paths.rootfsDir, "usr/local/lib/node_modules/@deepseek-ai/dsh")
        if (pkgDir.exists()) {
            onLog("清理不完整的 @deepseek-ai/dsh 残留目录…")
            pkgDir.deleteRecursively()
        }
        val binFile = paths.dshBinHostFile
        runCatching { android.system.Os.remove(binFile.absolutePath) }.onFailure { binFile.delete() }
    }

    private suspend fun installDshViaNpm(
        paths: LocalDshPaths,
        onProgress: (LocalDshInstallProgress) -> Unit,
        onLog: (String) -> Unit,
    ) {
        var lastError = ""
        for ((idx, registry) in NPM_REGISTRIES.withIndex()) {
            currentCoroutineContext().ensureActive()
            val label = if (idx == 0) "国内镜像源" else "官方 npm 源"
            onProgress(
                LocalDshInstallProgress(
                    step = LocalDshInstallStep.INSTALLING_DSH,
                    detail = "正在从 $label 安装 @deepseek-ai/dsh（首次需 1–3 分钟）…",
                    fraction = null,
                ),
            )
            onLog("开始执行 npm install -g @deepseek-ai/dsh --registry=$registry")
            val res = runGuestCommand(
                paths = paths,
                command = listOf(
                    "/usr/local/bin/node",
                    "/usr/local/lib/node_modules/npm/bin/npm-cli.js",
                    "install",
                    "-g",
                    "@deepseek-ai/dsh",
                    "--registry=$registry",
                    "--no-audit",
                    "--no-fund",
                    "--prefer-online",
                    "--loglevel=info",
                ),
                extraEnv = mapOf(
                    "npm_config_cache" to "/root/.npm",
                    "npm_config_fetch_retries" to "3",
                    "npm_config_fetch_retry_mintimeout" to "2000",
                ),
                onLog = { line ->
                    onLog(line)
                    val trimmed = line.trim()
                    if (trimmed.isNotEmpty() && !trimmed.startsWith("npm http")) {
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
                // 清理 npm 缓存节省手机存储
                File(paths.homeDir, ".npm").deleteRecursively()
                onLog("@deepseek-ai/dsh 安装成功（$label）")
                return
            }
            lastError = "exit=${res.exitCode}: ${res.output.lines().takeLast(6).joinToString(" | ")}"
            onLog("使用 $label 安装失败：$lastError")
        }
        throw IOException("安装 @deepseek-ai/dsh 失败：$lastError")
    }

    private suspend fun downloadWithMirrors(
        urls: List<String>,
        dest: File,
        step: LocalDshInstallStep,
        label: String,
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
