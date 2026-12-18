package com.dsh.remote.localdsh

import android.content.Context
import android.os.Build
import java.io.File

/**
 * 本机 DSH 在 Android App 私有存储中的目录布局与原生 PRoot 库路径解析。
 *
 * 目录约定：
 * - `filesDir/local-dsh/rootfs/`      Ubuntu 24.04 Base 根文件系统 + `/usr/local` 下的 Node.js 24 & `@deepseek-ai/dsh`
 * - `filesDir/local-dsh/rootfs/root`  容器内 `$HOME`（包含 `.dsh/` 与默认工作区 `workspace/`）
 * - `filesDir/local-dsh/state/`       本机运行状态（`meta.json`、`web.log`、`install.log`）
 * - `filesDir/local-dsh/proc-compat/` Android SELinux 阻止读取 `/proc` 节点时的只读兼容绑定文件
 * - `cacheDir/proot-tmp/`             PRoot 运行期临时目录（`PROOT_TMP_DIR`）
 */
class LocalDshPaths(
    val filesDir: File,
    val cacheDir: File,
    val nativeLibDir: File,
    val supportedAbis: List<String>,
) {
    val baseDir: File get() = File(filesDir, "local-dsh")
    val rootfsDir: File get() = File(baseDir, "rootfs")
    val homeDir: File get() = File(rootfsDir, "root")
    /** DSH 官方默认工作区路径（对齐 `dsh-api-workspace-controller` 的 `Documents/deepseek-harness/default-workspace`）。 */
    val defaultWorkspaceDir: File get() = File(homeDir, "Documents/deepseek-harness/default-workspace")
    val workspaceDir: File get() = File(homeDir, "workspace")
    val dshHomeDir: File get() = File(homeDir, ".dsh")
    val stateDir: File get() = File(baseDir, "state")
    val procCompatDir: File get() = File(baseDir, "proc-compat")
    val prootTmpDir: File get() = File(cacheDir, "proot-tmp")
    val downloadCacheDir: File get() = File(cacheDir, "local-dsh-dl")

    val metaFile: File get() = File(stateDir, "meta.json")
    val webLogFile: File get() = File(stateDir, "web.log")
    val installLogFile: File get() = File(stateDir, "install.log")
    val rootfsReadyMarker: File get() = File(stateDir, ".rootfs-ready")
    val nodeReadyMarker: File get() = File(stateDir, ".node-ready")
    val dshReadyMarker: File get() = File(stateDir, ".dsh-ready")
    val seccompProbeMarker: File get() = File(stateDir, ".seccomp-probe")

    /** 容器内 Node.js 可执行文件在宿主文件系统中的真实位置。 */
    val nodeBinaryHostFile: File get() = File(rootfsDir, "usr/local/bin/node")
    val npmBinaryHostFile: File get() = File(rootfsDir, "usr/local/bin/npm")
    val dshBinHostFile: File get() = File(rootfsDir, "usr/local/bin/dsh")
    /** 插件管理器（DSH pluginManager）在 PATH 上调用的 pnpm，从 npm 直装 DSH 时不会自带。 */
    val pnpmBinHostFile: File get() = File(rootfsDir, "usr/local/bin/pnpm")
    val pnpmEntryJsHostFile: File get() = File(rootfsDir, "usr/local/lib/node_modules/pnpm/bin/pnpm.cjs")
    val dshPackageJsonHostFile: File
        get() = File(rootfsDir, "usr/local/lib/node_modules/@deepseek-ai/dsh/package.json")
    val dshEntryJsHostFile: File
        get() = File(rootfsDir, "usr/local/lib/node_modules/@deepseek-ai/dsh/lib/bin.js")
    /** 本机 DSH 默认启动的 `web` profile 目录（对应容器内 `/root/.dsh/profiles/web`）。 */
    val dshWebProfileDir: File get() = File(dshHomeDir, "profiles/web")
    /** 安装到 `web` profile 的 BOT 模式插件（`dsh-quay-bot`）目录。 */
    val botPluginDirHostFile: File get() = File(dshWebProfileDir, "node_modules/dsh-quay-bot")
    val botPluginPackageJsonHostFile: File get() = File(botPluginDirHostFile, "package.json")
    /** QuayBot 自动生成的 Android MCP overlay patch 文件（对应容器内 `/root/.dsh/quaybot-android-mcp.patch.yml`）。 */
    val androidMcpPatchHostFile: File
        get() = File(dshHomeDir, "quaybot-android-mcp.patch.yml")

    /** 检查当前已安装的 DSH 是否包含 `@deepseek-ai/dsh-mcp-client` 插件（支持自动注入 Android MCP）。 */
    fun hasDshMcpClientPlugin(): Boolean {
        val nested = File(rootfsDir, "usr/local/lib/node_modules/@deepseek-ai/dsh/node_modules/@deepseek-ai/dsh-mcp-client")
        val hoisted = File(rootfsDir, "usr/local/lib/node_modules/@deepseek-ai/dsh-mcp-client")
        return nested.isDirectory || hoisted.isDirectory
    }

    /** nativeLibraryDir 中的 PRoot 原生二进制文件。 */
    val prootBin: File get() = File(nativeLibDir, "libproot.so")
    val prootLoader: File get() = File(nativeLibDir, "libproot-loader.so")
    val prootLoader32: File get() = File(nativeLibDir, "libproot-loader32.so")
    val tallocLib: File get() = File(nativeLibDir, "libtalloc.so")
    val shmemLib: File get() = File(nativeLibDir, "libandroid-shmem.so")

    /** 当前设备首选架构（仅 64 位架构受 Node 24 与 Ubuntu 24.04 支持）。 */
    val primaryAbi: String
        get() = when {
            supportedAbis.any { it == "arm64-v8a" } -> "arm64-v8a"
            supportedAbis.any { it == "x86_64" } -> "x86_64"
            else -> supportedAbis.firstOrNull().orEmpty()
        }

    val isAbiSupported: Boolean
        get() = primaryAbi == "arm64-v8a" || primaryAbi == "x86_64"

    /** Ubuntu Base 对应架构标识。 */
    val ubuntuArch: String
        get() = if (primaryAbi == "x86_64") "amd64" else "arm64"

    /** Node.js 官方发布包对应架构标识。 */
    val nodeArch: String
        get() = if (primaryAbi == "x86_64") "x64" else "arm64"

    fun hasNativeProotAssets(): Boolean =
        prootBin.isFile && prootLoader.isFile && tallocLib.isFile && shmemLib.isFile

    fun ensureBaseDirectories() {
        baseDir.mkdirs()
        rootfsDir.mkdirs()
        stateDir.mkdirs()
        procCompatDir.mkdirs()
        prootTmpDir.mkdirs()
        downloadCacheDir.mkdirs()
    }

    /** 估算本机 DSH 环境当前占用的磁盘字节数。 */
    fun estimateDiskUsageBytes(): Long {
        if (!baseDir.exists()) return 0L
        var total = 0L
        baseDir.walkTopDown().onFail { _, _ -> }.forEach { f ->
            if (f.isFile) total += f.length()
        }
        return total
    }

    companion object {
        fun from(context: Context): LocalDshPaths = LocalDshPaths(
            filesDir = context.filesDir,
            cacheDir = context.cacheDir,
            nativeLibDir = File(context.applicationInfo.nativeLibraryDir),
            supportedAbis = Build.SUPPORTED_ABIS?.toList().orEmpty(),
        )
    }
}
