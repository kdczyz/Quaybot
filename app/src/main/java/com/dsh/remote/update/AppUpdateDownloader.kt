package com.dsh.remote.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.dsh.remote.localdsh.LocalDshBundle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * APK 更新包下载与安装器：
 * - 复用大陆 GitHub 镜像前缀 + 官方直链自动回退策略，加速国内下载；
 * - 下载过程实时回调进度，支持协程取消与断点前旧包清理；
 * - 落盘后强制校验 APK/ZIP 文件魔数（防止代理返回 HTML 错误页）以及可选 `.sha256` 哈希校验；
 * - 调起系统软件包安装器前检查 Android 8+「允许安装未知应用」权限并给出明确结果。
 */
object AppUpdateDownloader {

    private const val APK_MIME = "application/vnd.android.package-archive"
    private const val UPDATES_SUBDIR = "updates"

    private val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val metaClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /** 构造候选下载链接列表（大陆加速镜像优先，GitHub 官方直链兜底）。 */
    fun candidateDownloadUrls(rawUrl: String): List<Pair<String, String>> {
        val clean = rawUrl.trim()
        if (clean.isBlank()) return emptyList()
        val list = mutableListOf<Pair<String, String>>()
        if (clean.startsWith("https://github.com/", ignoreCase = true)) {
            LocalDshBundle.CHINA_GH_MIRROR_PREFIXES.forEachIndexed { idx, prefix ->
                list += ("镜像源 ${idx + 1}" to "$prefix$clean")
            }
            list += ("GitHub 官方源" to clean)
        } else {
            list += ("直连源" to clean)
        }
        return list
    }

    /** 更新包缓存目录（已被 `file_paths.xml` 中的 `cache_root` 暴露给 FileProvider）。 */
    fun updatesDir(context: Context): File = File(context.cacheDir, UPDATES_SUBDIR).apply {
        if (!exists()) mkdirs()
    }

    /** 为指定 Release 计算本地缓存文件路径。 */
    fun targetApkFile(context: Context, asset: AppReleaseAsset): File {
        val safeName = asset.name.replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            .ifBlank { "QuayBot-update.apk" }
        return File(updatesDir(context), safeName)
    }

    /** 检查是否已经存在完整且合法的本地 APK 缓存。 */
    fun findCachedApk(context: Context, asset: AppReleaseAsset): File? {
        val file = targetApkFile(context, asset)
        if (!file.exists() || !file.isFile) return null
        if (asset.sizeBytes > 0L && file.length() != asset.sizeBytes) return null
        if (!hasZipMagic(file)) return null
        return file
    }

    /**
     * 下载 APK 至应用缓存目录 `cache/updates/`，并校验文件完整性。
     * @param onProgress `(receivedBytes, totalBytes, sourceLabel)`
     */
    suspend fun downloadApk(
        context: Context,
        release: AppReleaseInfo,
        onProgress: (received: Long, total: Long, sourceLabel: String) -> Unit = { _, _, _ -> },
    ): Result<File> = runCatching {
        val asset = release.apkAsset
            ?: throw IOException("该版本未提供可直接下载的 APK 安装包，请前往 GitHub 页面查看")

        val expectedSha256 = release.sha256Asset?.let { fetchExpectedSha256(it.downloadUrl) }

        // 命中本地有效缓存时直接复用
        val cached = findCachedApk(context, asset)
        if (cached != null && (expectedSha256.isNullOrBlank() || LocalDshBundle.verifySha256(cached, expectedSha256))) {
            onProgress(cached.length(), cached.length(), "本地缓存")
            return@runCatching cached
        }

        val dir = updatesDir(context)
        val target = targetApkFile(context, asset)
        // 清理其他旧版本残留安装包，防止缓存膨胀
        dir.listFiles()?.forEach { old ->
            if (old.isFile && old.name != target.name) {
                runCatching { old.delete() }
            }
        }

        val candidates = candidateDownloadUrls(asset.downloadUrl)
        var lastError: Throwable? = null

        for ((label, url) in candidates) {
            currentCoroutineContext().ensureActive()
            val partFile = File(dir, "${target.name}.part")
            runCatching { if (partFile.exists()) partFile.delete() }
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "QuayBot-Android/Updater")
                    .build()
                downloadClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("$label 返回 HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IOException("$label 响应体为空")
                    val contentLength = body.contentLength().takeIf { it > 0L } ?: asset.sizeBytes
                    var received = 0L
                    var lastEmitAt = 0L
                    onProgress(0L, contentLength, label)

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                received += n
                                val now = System.currentTimeMillis()
                                if (now - lastEmitAt >= 120L || (contentLength > 0L && received >= contentLength)) {
                                    lastEmitAt = now
                                    onProgress(received, contentLength, label)
                                }
                            }
                            out.flush()
                        }
                    }

                    if (received <= 0L || !hasZipMagic(partFile)) {
                        throw IOException("$label 返回的文件不是有效 APK 安装包")
                    }
                    if (asset.sizeBytes > 0L && partFile.length() != asset.sizeBytes) {
                        throw IOException("$label 文件大小不完整（${partFile.length()} / ${asset.sizeBytes}）")
                    }
                    if (!expectedSha256.isNullOrBlank() && !LocalDshBundle.verifySha256(partFile, expectedSha256)) {
                        throw IOException("$label 文件 SHA-256 校验未通过")
                    }
                    if (target.exists()) target.delete()
                    if (!partFile.renameTo(target)) {
                        partFile.copyTo(target, overwrite = true)
                        partFile.delete()
                    }
                    onProgress(target.length(), target.length(), label)
                    return@runCatching target
                }
            } catch (ce: CancellationException) {
                runCatching { if (partFile.exists()) partFile.delete() }
                throw ce
            } catch (t: Throwable) {
                runCatching { if (partFile.exists()) partFile.delete() }
                lastError = t
            }
        }
        throw lastError ?: IOException("所有下载源均不可达，请稍后重试或前往 GitHub 页面手动下载")
    }

    /** 拉取可选 `.sha256` 校验文件中的 64 位十六进制摘要；失败时返回 null（不阻断无校验文件的安装）。 */
    private fun fetchExpectedSha256(url: String): String? {
        for ((_, candidateUrl) in candidateDownloadUrls(url)) {
            val digest = runCatching {
                val req = Request.Builder()
                    .url(candidateUrl)
                    .header("User-Agent", "QuayBot-Android/Updater")
                    .build()
                metaClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string().orEmpty()
                    Regex("""\b([0-9a-fA-F]{64})\b""").find(body)?.groupValues?.getOrNull(1)?.lowercase()
                }
            }.getOrNull()
            if (!digest.isNullOrBlank()) return digest
        }
        return null
    }

    /** 校验文件头部是否为 ZIP/APK 魔数 `PK\x03\x04`，杜绝将 HTML 报错页误存为 APK。 */
    internal fun hasZipMagic(file: File): Boolean {
        if (!file.exists() || file.length() < 4L) return false
        return runCatching {
            val header = ByteArray(4)
            FileInputStream(file).use { fis ->
                if (fis.read(header) != 4) return false
            }
            header[0] == 0x50.toByte() &&
                header[1] == 0x4B.toByte() &&
                header[2] == 0x03.toByte() &&
                header[3] == 0x04.toByte()
        }.getOrElse { false }
    }

    /** Android 8+ 检查是否已授权「安装未知应用」。 */
    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrElse { true }
        } else {
            true
        }
    }

    /** 打开系统「安装未知应用」授权页面。 */
    fun openUnknownSourcesSettings(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrElse { false }
    }

    /** 调起系统软件包安装器安装指定 APK 文件。 */
    sealed class InstallLaunchResult {
        data object Launched : InstallLaunchResult()
        data object NeedsUnknownSourcesPermission : InstallLaunchResult()
        data class Failed(val reason: String) : InstallLaunchResult()
    }

    fun launchApkInstaller(context: Context, apkFile: File): InstallLaunchResult {
        if (!apkFile.exists() || !apkFile.isFile) {
            return InstallLaunchResult.Failed("安装包文件不存在，请重新下载")
        }
        if (!canRequestPackageInstalls(context)) {
            openUnknownSourcesSettings(context)
            return InstallLaunchResult.NeedsUnknownSourcesPermission
        }
        return runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, APK_MIME)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            InstallLaunchResult.Launched
        }.getOrElse { err ->
            InstallLaunchResult.Failed(err.message ?: "无法拉起系统安装器")
        }
    }

    /** 构建直接打开已下载 APK 的 Intent（用于通知栏下载完成点击直装）。 */
    fun buildInstallIntent(context: Context, apkFile: File): Intent? {
        if (!apkFile.exists() || !apkFile.isFile) return null
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        }.getOrNull() ?: return null
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /** 用外部浏览器打开 GitHub Release 页面。 */
    fun openReleasePage(context: Context, url: String): Boolean {
        val target = url.trim().ifBlank { GitHubReleaseChecker.RELEASES_PAGE_URL }
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrElse { false }
    }
}
