package com.dsh.remote.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract

/**
 * 下载落地位置与通知偏好（设置页可改，默认跟随系统下载目录）。
 *
 * 自定义目录走 SAF（`ACTION_OPEN_DOCUMENT_TREE`）持久授权，不需要任何存储权限，
 * 卸载重装或授权失效时自动回落系统下载目录，避免下载链路因授权丢失而中断。
 */
data class DownloadPreferences(
    /** 通知栏显示实时下载进度。 */
    val notifyProgress: Boolean = true,
    /** 下载完成后发送通知（带「打开」按钮）。 */
    val notifyCompleted: Boolean = true,
    /** 图片等媒体优先保存到相册 Pictures/DSH。 */
    val galleryForImages: Boolean = true,
    /** 自定义下载目录的 SAF tree URI；为空表示使用系统下载目录。 */
    val treeUri: String = "",
    /** 自定义目录的展示名，如「Download/项目资料」。 */
    val treeLabel: String = "",
) {
    val hasCustomDirectory: Boolean get() = treeUri.isNotBlank()

    /** 设置页与下载结果里展示的目录名。 */
    val directoryLabel: String
        get() = if (hasCustomDirectory) treeLabel.ifBlank { "自定义目录" } else "系统下载目录（Download）"
}

/** [DownloadPreferences] 的本地持久化与 SAF 授权管理。 */
object DownloadPrefsStore {

    private const val PREF_FILE = "dsh-downloads"
    private const val KEY_NOTIFY_PROGRESS = "notify_progress"
    private const val KEY_NOTIFY_COMPLETED = "notify_completed"
    private const val KEY_GALLERY_IMAGES = "gallery_images"
    private const val KEY_TREE_URI = "tree_uri"
    private const val KEY_TREE_LABEL = "tree_label"

    fun load(context: Context): DownloadPreferences {
        val sp = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        return DownloadPreferences(
            notifyProgress = sp.getBoolean(KEY_NOTIFY_PROGRESS, true),
            notifyCompleted = sp.getBoolean(KEY_NOTIFY_COMPLETED, true),
            galleryForImages = sp.getBoolean(KEY_GALLERY_IMAGES, true),
            treeUri = sp.getString(KEY_TREE_URI, "").orEmpty(),
            treeLabel = sp.getString(KEY_TREE_LABEL, "").orEmpty(),
        )
    }

    fun save(context: Context, prefs: DownloadPreferences) {
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_NOTIFY_PROGRESS, prefs.notifyProgress)
            .putBoolean(KEY_NOTIFY_COMPLETED, prefs.notifyCompleted)
            .putBoolean(KEY_GALLERY_IMAGES, prefs.galleryForImages)
            .putString(KEY_TREE_URI, prefs.treeUri)
            .putString(KEY_TREE_LABEL, prefs.treeLabel)
            .apply()
    }

    /**
     * 记住用户选择的目录：持久化读写授权 + 展示名。
     * 授权失败（部分 ROM 限制）时返回 null，调用方回落系统下载目录。
     */
    fun adoptTree(context: Context, uri: Uri): DownloadPreferences? {
        val resolver = context.contentResolver
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { resolver.takePersistableUriPermission(uri, flags) }
            .onFailure {
                // 部分 ROM 只允许读授权：至少保证本次可读，写失败会在下载时回落
                runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
        if (!probeWritable(context, uri)) return null
        val label = treeLabelOf(uri)
        val next = load(context).copy(treeUri = uri.toString(), treeLabel = label)
        save(context, next)
        return next
    }

    /**
     * 选中目录时真实写一个探针文件验证可写，避免选完才发现下载失败。
     * 部分 provider 拒绝隐藏文件或特定 MIME，依次换名重试一次再判定不可写。
     */
    private fun probeWritable(context: Context, treeUri: Uri): Boolean = runCatching {
        val resolver = context.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri),
        )
        for (name in listOf(".dsh-write-test", "dsh-write-test.txt")) {
            val probe = runCatching {
                DocumentsContract.createDocument(resolver, parent, "application/octet-stream", name)
            }.getOrNull()
            if (probe != null) {
                runCatching { DocumentsContract.deleteDocument(resolver, probe) }
                return@runCatching true
            }
        }
        false
    }.getOrDefault(false)

    fun clearTree(context: Context): DownloadPreferences {
        val resolver = context.contentResolver
        val current = load(context)
        if (current.treeUri.isNotBlank()) {
            runCatching {
                resolver.releasePersistableUriPermission(
                    Uri.parse(current.treeUri),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        val next = current.copy(treeUri = "", treeLabel = "")
        save(context, next)
        return next
    }

    /** `content://…/tree/primary%3ADownload%2F项目` → `Download/项目`。 */
    fun treeLabelOf(uri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull().orEmpty()
        if (docId.isBlank()) return uri.lastPathSegment?.substringAfterLast(':').orEmpty().ifBlank { "自定义目录" }
        val relative = docId.substringAfter(':', "").trim('/')
        return relative.ifBlank { if (docId.startsWith("primary")) "内部存储" else docId.substringBefore(':') }
    }
}
