package com.dsh.remote.download

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 产物下载的本地落盘与打开。
 *
 * 落盘优先级：
 * 1. 用户在设置里选的 SAF 自定义目录（持久授权，无需存储权限；失效时自动回落）；
 * 2. 图片且开启「保存到相册」→ 系统相册 `Pictures/DSH`；
 * 3. 其余 → 系统下载目录 `Download/`（Android 10+ 走 MediaStore，低版本走公共目录/应用专属目录）。
 *
 * 每个分支都返回可直接用于 ACTION_VIEW 的 URI，因此下载完成后能立即「打开」。
 */
object LocalDownloadStore {

    fun resolveMime(fileName: String, hint: String = ""): String {
        val cleaned = hint.substringBefore(';').trim()
        if (cleaned.isNotBlank() && cleaned != "application/octet-stream") return cleaned
        val ext = DownloadFormat.extensionOf(fileName)
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    suspend fun save(
        context: Context,
        fileName: String,
        bytes: ByteArray,
        asPhoto: Boolean = false,
        prefs: DownloadPreferences = DownloadPrefsStore.load(context),
        mimeHint: String = "",
    ): Result<SavedDownload> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = DownloadFormat.sanitizeFileName(
                DownloadFormat.ensureExtension(
                    DownloadFormat.sanitizeFileName(fileName),
                    resolveMime(fileName, mimeHint),
                ),
            )
            val mime = resolveMime(safeName, mimeHint)

            if (prefs.hasCustomDirectory) {
                val tree = runCatching { Uri.parse(prefs.treeUri) }.getOrNull()
                if (tree != null) {
                    val safSaved = runCatching { saveIntoSafTree(context, tree, safeName, mime, bytes) }.getOrNull()
                    if (safSaved != null) return@withContext Result.success(safSaved)
                    // 自定义目录授权失效/不可写：回落系统下载目录，并在结果里标注降级原因
                    val fallback = saveToSystem(context, safeName, mime, bytes, asPhoto && prefs.galleryForImages)
                    return@withContext Result.success(
                        fallback.copy(note = "自定义下载目录不可写，已保存到 ${fallback.location}"),
                    )
                }
            }
            saveToSystem(context, safeName, mime, bytes, asPhoto && prefs.galleryForImages)
        }
    }

    /**
     * 磁盘流式落盘：将临时文件 [sourceFile] 以 64KB 分块复制到 SAF / MediaStore / 公共下载目录，
     * 全程不把整个文件读进内存，避免下载 APK 或大压缩包时触发 OOM / ANR。
     */
    suspend fun saveFromFile(
        context: Context,
        fileName: String,
        sourceFile: File,
        asPhoto: Boolean = false,
        prefs: DownloadPreferences = DownloadPrefsStore.load(context),
        mimeHint: String = "",
    ): Result<SavedDownload> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = DownloadFormat.sanitizeFileName(
                DownloadFormat.ensureExtension(
                    DownloadFormat.sanitizeFileName(fileName),
                    resolveMime(fileName, mimeHint),
                ),
            )
            val mime = resolveMime(safeName, mimeHint)
            val totalSize = sourceFile.length().coerceAtLeast(0L)

            if (prefs.hasCustomDirectory) {
                val tree = runCatching { Uri.parse(prefs.treeUri) }.getOrNull()
                if (tree != null) {
                    val safSaved = runCatching {
                        saveFileIntoSafTree(context, tree, safeName, mime, sourceFile, totalSize)
                    }.getOrNull()
                    if (safSaved != null) return@withContext Result.success(safSaved)
                    val fallback = saveFileToSystem(context, safeName, mime, sourceFile, totalSize, asPhoto && prefs.galleryForImages)
                    return@withContext Result.success(
                        fallback.copy(note = "自定义下载目录不可写，已保存到 ${fallback.location}"),
                    )
                }
            }
            saveFileToSystem(context, safeName, mime, sourceFile, totalSize, asPhoto && prefs.galleryForImages)
        }
    }

    /**
     * 异步打开已下载文件：先尝试直接拉起查看器；若需复制大文件（如 APK / SAF URI）到私有缓存再通过
     * FileProvider 交付，复制工作在 IO 线程完成，绝不阻塞主线程导致 ANR。
     */
    suspend fun openAsync(context: Context, saved: SavedDownload): Result<Unit> = runCatching {
        if (!saved.canOpen) throw IllegalStateException("该文件没有可打开的本地路径")
        val rawUri = Uri.parse(saved.uriString)
        val mime = viewMime(saved)
        val isSafDocument = rawUri.scheme == "content" &&
            rawUri.authority?.contains("documents", ignoreCase = true) == true
        val usableScheme = rawUri.scheme == "content" || rawUri.scheme == "file"

        if (usableScheme && !isSafDocument) {
            val openedDirect = withContext(Dispatchers.Main) {
                startView(context, rawUri, mime) || startView(context, rawUri, "*/*")
            }
            if (openedDirect) return@runCatching Unit
        }

        val copy = withContext(Dispatchers.IO) {
            privateCopyUri(context, rawUri, saved.fileName).getOrNull()
        } ?: throw IllegalStateException("无法准备可打开的文件副本")

        val openedCopy = withContext(Dispatchers.Main) {
            startView(context, copy, mime) ||
                startView(context, copy, "*/*") ||
                startSend(context, copy, mime)
        }
        if (!openedCopy) {
            throw IllegalStateException("手机上暂无可以打开 ${saved.fileName} 的应用，文件已保存在 ${saved.location}")
        }
    }

    /**
     * 打开已下载的文件：交给手机上能处理这种文件类型的 app。
     *
     * 产物卡片点「打开」没反应，实测有三类原因，这里逐条兜住：
     * 1. 自定义下载目录留下的是 SAF 文档 URI（`…documents/tree/…`），第三方查看器拿到这种 URI
     *    读不出内容，表现就是「点了没反应」——这种情况先在应用私有缓存里落一份，改用自家
     *    FileProvider URI 交付；
     * 2. 扩展名不在系统 MimeTypeMap 里（.md/.kt/.py/.zip…）时 MIME 退成 octet-stream，
     *    没有 app 声明能处理，系统直接抛 ActivityNotFoundException —— 这里按扩展名补 MIME，
     *    并退一步放开类型（通配 MIME），让系统把所有「能看文件」的 app 列出来给用户挑；
     * 3. 连通配 MIME 都没有 app 接，最后走分享面板，并把失败原因抛回给调用方（Toast 可见）。
     */
    fun open(context: Context, saved: SavedDownload): Result<Unit> = runCatching {
        if (!saved.canOpen) throw IllegalStateException("该文件没有可打开的本地路径")
        val rawUri = Uri.parse(saved.uriString)
        val mime = viewMime(saved)

        val isSafDocument = rawUri.scheme == "content" &&
            rawUri.authority?.contains("documents", ignoreCase = true) == true
        val usableScheme = rawUri.scheme == "content" || rawUri.scheme == "file"

        // 第一轮：原 URI 直接交给系统（自家 FileProvider / MediaStore 下载项都能被查看器读到）。
        // SAF 文档 URI 跳过这一轮：第三方 app 读不出内容，只会静默失败。
        if (usableScheme && !isSafDocument) {
            if (startView(context, rawUri, mime)) return@runCatching Unit
            // MIME 精确匹配无果：放开类型，让系统列出可用的 app 由用户挑
            if (startView(context, rawUri, "*/*")) return@runCatching Unit
        }

        // 第二轮：在应用私有缓存里落一份副本，用自家 FileProvider URI 交付（授权最可靠）。
        val copy = privateCopyUri(context, rawUri, saved.fileName).getOrNull()
            ?: throw IllegalStateException("无法准备可打开的文件副本")
        if (startView(context, copy, mime)) return@runCatching Unit
        if (startView(context, copy, "*/*")) return@runCatching Unit

        // 第三轮：分享面板兜底，任何能接收文件的 app 都能拿到。
        if (startSend(context, copy, mime)) return@runCatching Unit
        throw IllegalStateException("手机上暂无可以打开 ${saved.fileName} 的应用，文件已保存在 ${saved.location}")
    }

    /** 交给系统「用哪个 app 打开」的入口：显式 ACTION_VIEW，失败时由调用方降级。 */
    private fun startView(context: Context, uri: Uri, mime: String): Boolean = try {
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(view)
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        false
    } catch (e: Exception) {
        false
    }

    /** 兜底：分享面板（任何能接收文件的 app 都能拿到这份文件）。 */
    private fun startSend(context: Context, uri: Uri, mime: String): Boolean = try {
        val share = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(share, "打开文件").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
        true
    } catch (e: Exception) {
        false
    }

    /** 查看器能读懂的 URI：把已保存文件复制到应用私有缓存，用自家 FileProvider 交付。 */
    private fun privateCopyUri(context: Context, source: Uri, fileName: String): Result<Uri> = runCatching {
        val safeName = DownloadFormat.sanitizeFileName(fileName.ifBlank { "open-${System.currentTimeMillis()}" }, "open-file")
        val dir = File(context.cacheDir, "open")
        if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("无法创建临时目录")
        val target = File(dir, safeName)
        context.contentResolver.openInputStream(source)?.use { input ->
            java.io.FileOutputStream(target).use { out -> input.copyTo(out, 64 * 1024) }
        } ?: throw IllegalStateException("无法读取已保存的文件")
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
    }

    /**
     * 打开用的 MIME：纯逻辑表修正常见扩展名，再让系统映射处理图片、PDF 等其它类型。
     */
    private fun viewMime(saved: SavedDownload): String {
        return DownloadFormat.viewMime(saved.fileName, saved.mimeType)
            .ifBlank { resolveMime(saved.fileName) }
            .ifBlank { "application/octet-stream" }
    }

    /**
     * 打开当前下载目录：自定义目录直接跳 SAF 目录树；默认目录交给系统「文件」应用的
     * `downloads` root（避免 file:// URI 在 Android 7+ 触发 FileUriExposedException）。
     */
    fun openDirectory(context: Context, prefs: DownloadPreferences): Result<Unit> = runCatching {
        val target: Uri = if (prefs.hasCustomDirectory) {
            Uri.parse(prefs.treeUri)
        } else {
            DocumentsContract.buildRootUri(EXTERNAL_STORAGE_AUTHORITY, "downloads")
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(target, DocumentsContract.Document.MIME_TYPE_DIR)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    /** 系统 ExternalStorageProvider 的 authority（用于跳转下载目录 root）。 */
    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    // =========================================================================
    // 落盘实现
    // =========================================================================

    private fun saveIntoSafTree(
        context: Context,
        tree: Uri,
        fileName: String,
        mime: String,
        bytes: ByteArray,
    ): SavedDownload {
        val resolver = context.contentResolver
        val parentDoc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val created = DocumentsContract.createDocument(resolver, parentDoc, mime, fileName)
            ?: throw IllegalStateException("自定义下载目录不可写")
        val finalName = queryDisplayName(resolver, created) ?: fileName
        try {
            val out = resolver.openOutputStream(created, "w")
                ?: throw IllegalStateException("无法写入自定义下载目录")
            out.use { it.write(bytes) }
        } catch (t: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, created) }
            throw t
        }
        val label = DownloadPrefsStore.treeLabelOf(tree)
        return SavedDownload(
            location = "$label/$finalName",
            uriString = created.toString(),
            fileName = finalName,
            mimeType = mime,
            sizeBytes = bytes.size.toLong(),
        )
    }

    private fun saveToSystem(
        context: Context,
        fileName: String,
        mime: String,
        bytes: ByteArray,
        toGallery: Boolean,
    ): SavedDownload {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return saveToMediaStore(context, fileName, mime, bytes, toGallery)
        }
        return saveToLegacyPath(context, fileName, mime, bytes, toGallery)
    }

    private fun saveToMediaStore(
        context: Context,
        fileName: String,
        mime: String,
        bytes: ByteArray,
        toGallery: Boolean,
    ): SavedDownload {
        val resolver = context.contentResolver
        val asImage = toGallery && mime.startsWith("image/")
        val relative = if (asImage) "${Environment.DIRECTORY_PICTURES}/DSH" else Environment.DIRECTORY_DOWNLOADS
        val collection = if (asImage) {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Downloads.EXTERNAL_CONTENT_URI
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values)
            ?: throw IllegalStateException("无法创建本地保存文件")
        try {
            val out = resolver.openOutputStream(uri)
                ?: throw IllegalStateException("无法写入文件输出流")
            out.use { it.write(bytes) }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        val finalName = queryDisplayName(resolver, uri) ?: fileName
        return SavedDownload(
            location = if (asImage) "相册/DSH/$finalName" else "下载/$finalName",
            uriString = uri.toString(),
            fileName = finalName,
            mimeType = mime,
            sizeBytes = bytes.size.toLong(),
        )
    }

    @Suppress("DEPRECATION")
    private fun saveToLegacyPath(
        context: Context,
        fileName: String,
        mime: String,
        bytes: ByteArray,
        toGallery: Boolean,
    ): SavedDownload {
        val dirType = if (toGallery) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOWNLOADS
        val publicDir = Environment.getExternalStoragePublicDirectory(dirType)
        val baseDir = if (toGallery && publicDir != null) File(publicDir, "DSH") else publicDir
        val writable = baseDir != null && (baseDir.exists() || baseDir.mkdirs()) && baseDir.canWrite()
        val dir = if (writable) baseDir!! else (context.getExternalFilesDir(dirType) ?: context.filesDir)
        var target = File(dir, fileName)
        if (target.exists()) {
            var i = 1
            while (target.exists() && i < 1000) {
                target = File(dir, DownloadFormat.withSuffix(fileName, i.toString()))
                i++
            }
        }
        target.writeBytes(bytes)
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
        }.getOrNull()
        val prefix = if (writable) {
            if (toGallery) "相册/DSH/" else "下载/"
        } else {
            ""
        }
        return SavedDownload(
            location = (prefix + target.name).ifBlank { target.absolutePath },
            uriString = uri?.toString().orEmpty(),
            fileName = target.name,
            mimeType = mime,
            sizeBytes = bytes.size.toLong(),
        )
    }

    private fun copyFileToStream(sourceFile: File, out: java.io.OutputStream) {
        java.io.FileInputStream(sourceFile).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.flush()
        }
    }

    private fun saveFileIntoSafTree(
        context: Context,
        tree: Uri,
        fileName: String,
        mime: String,
        sourceFile: File,
        sizeBytes: Long,
    ): SavedDownload {
        val resolver = context.contentResolver
        val parentDoc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val created = DocumentsContract.createDocument(resolver, parentDoc, mime, fileName)
            ?: throw IllegalStateException("自定义下载目录不可写")
        val finalName = queryDisplayName(resolver, created) ?: fileName
        try {
            val out = resolver.openOutputStream(created, "w")
                ?: throw IllegalStateException("无法写入自定义下载目录")
            out.use { copyFileToStream(sourceFile, it) }
        } catch (t: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, created) }
            throw t
        }
        val label = DownloadPrefsStore.treeLabelOf(tree)
        return SavedDownload(
            location = "$label/$finalName",
            uriString = created.toString(),
            fileName = finalName,
            mimeType = mime,
            sizeBytes = sizeBytes,
        )
    }

    private fun saveFileToSystem(
        context: Context,
        fileName: String,
        mime: String,
        sourceFile: File,
        sizeBytes: Long,
        toGallery: Boolean,
    ): SavedDownload {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return saveFileToMediaStore(context, fileName, mime, sourceFile, sizeBytes, toGallery)
        }
        return saveFileToLegacyPath(context, fileName, mime, sourceFile, sizeBytes, toGallery)
    }

    private fun saveFileToMediaStore(
        context: Context,
        fileName: String,
        mime: String,
        sourceFile: File,
        sizeBytes: Long,
        toGallery: Boolean,
    ): SavedDownload {
        val resolver = context.contentResolver
        val asImage = toGallery && mime.startsWith("image/")
        val relative = if (asImage) "${Environment.DIRECTORY_PICTURES}/DSH" else Environment.DIRECTORY_DOWNLOADS
        val collection = if (asImage) {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Downloads.EXTERNAL_CONTENT_URI
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values)
            ?: throw IllegalStateException("无法创建本地保存文件")
        try {
            val out = resolver.openOutputStream(uri)
                ?: throw IllegalStateException("无法写入文件输出流")
            out.use { copyFileToStream(sourceFile, it) }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        val finalName = queryDisplayName(resolver, uri) ?: fileName
        return SavedDownload(
            location = if (asImage) "相册/DSH/$finalName" else "下载/$finalName",
            uriString = uri.toString(),
            fileName = finalName,
            mimeType = mime,
            sizeBytes = sizeBytes,
        )
    }

    @Suppress("DEPRECATION")
    private fun saveFileToLegacyPath(
        context: Context,
        fileName: String,
        mime: String,
        sourceFile: File,
        sizeBytes: Long,
        toGallery: Boolean,
    ): SavedDownload {
        val dirType = if (toGallery) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOWNLOADS
        val publicDir = Environment.getExternalStoragePublicDirectory(dirType)
        val baseDir = if (toGallery && publicDir != null) File(publicDir, "DSH") else publicDir
        val writable = baseDir != null && (baseDir.exists() || baseDir.mkdirs()) && baseDir.canWrite()
        val dir = if (writable) baseDir!! else (context.getExternalFilesDir(dirType) ?: context.filesDir)
        var target = File(dir, fileName)
        if (target.exists()) {
            var i = 1
            while (target.exists() && i < 1000) {
                target = File(dir, DownloadFormat.withSuffix(fileName, i.toString()))
                i++
            }
        }
        java.io.FileOutputStream(target).use { copyFileToStream(sourceFile, it) }
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
        }.getOrNull()
        val prefix = if (writable) {
            if (toGallery) "相册/DSH/" else "下载/"
        } else {
            ""
        }
        return SavedDownload(
            location = (prefix + target.name).ifBlank { target.absolutePath },
            uriString = uri?.toString().orEmpty(),
            fileName = target.name,
            mimeType = mime,
            sizeBytes = sizeBytes,
        )
    }

    private fun queryDisplayName(resolver: android.content.ContentResolver, uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) c.getString(idx)?.takeIf { it.isNotBlank() } else null
            } else null
        }
    }.getOrNull()
}
