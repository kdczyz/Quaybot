package com.dsh.remote.download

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

    /** 打开已下载的文件：优先系统查看器，没有可用查看器时退回「分享」面板。 */
    fun open(context: Context, saved: SavedDownload): Result<Unit> = runCatching {
        if (!saved.canOpen) throw IllegalStateException("该文件没有可打开的本地路径")
        val uri = Uri.parse(saved.uriString)
        val mime = saved.mimeType.ifBlank { "application/octet-stream" }
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching { context.startActivity(view) }.isSuccess
        if (!launched) {
            val share = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(share, "打开 ${saved.fileName}").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(chooser)
        }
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

    private fun queryDisplayName(resolver: android.content.ContentResolver, uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) c.getString(idx)?.takeIf { it.isNotBlank() } else null
            } else null
        }
    }.getOrNull()
}
