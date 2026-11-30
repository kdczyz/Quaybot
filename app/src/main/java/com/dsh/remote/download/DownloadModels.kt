package com.dsh.remote.download

import java.util.Locale

/**
 * 下载模块的纯数据模型（不依赖 Android API，便于单元测试）。
 *
 * 产物下载的三段生命周期：拉取（RUNNING）→ 落盘（RUNNING，字节已到齐）→ 完成（DONE，可打开）。
 * [DownloadTaskState] 是 UI 与通知共同消费的唯一状态来源。
 */

/** 一次产物下载所处的阶段。 */
enum class DownloadPhase {
    /** 正在从网关拉取字节。 */
    RUNNING,

    /** 写入本地存储中（字节已全部到达）。 */
    SAVING,

    /** 已保存到本地，可点击「打开」。 */
    DONE,

    /** 下载或落盘失败。 */
    FAILED,
}

/** 落盘成功后的本地文件句柄：既能展示给人看，也能直接用于 ACTION_VIEW 打开。 */
data class SavedDownload(
    /** 展示用位置，如「下载/报告.pdf」「Download/项目/报告.pdf」。 */
    val location: String,
    /** 可直接用于打开的可访问 URI 字符串（content:// 或 FileProvider URI）。 */
    val uriString: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    /** 落盘过程中的降级提示（如自定义目录授权失效已回落系统下载目录）。 */
    val note: String = "",
) {
    val canOpen: Boolean get() = uriString.isNotBlank()
}

/** 对话交付文件（presented）下载任务的稳定 key，UI 与 ViewModel 共用同一命名。 */
fun presentedDownloadKey(path: String): String = "presented:${path.trim()}"

/** 单文件网关产物下载任务的稳定 key。 */
fun artifactDownloadKey(artifactId: String): String = "artifact:${artifactId.trim()}"

/** 批量打包 ZIP 下载任务的稳定 key。 */
const val BUNDLE_DOWNLOAD_KEY: String = "bundle"

/** 单次产物下载任务的可观察状态。 */
data class DownloadTaskState(
    /** 稳定任务键，如 `artifact:<id>` / `bundle` / `presented:<path>`。 */
    val key: String,
    val fileName: String,
    val phase: DownloadPhase = DownloadPhase.RUNNING,
    val bytesReceived: Long = 0L,
    val bytesTotal: Long = 0L,
    val saved: SavedDownload? = null,
    val error: String? = null,
    val startedAt: Long = System.currentTimeMillis(),
) {
    val isRunning: Boolean get() = phase == DownloadPhase.RUNNING || phase == DownloadPhase.SAVING
    val isFinished: Boolean get() = phase == DownloadPhase.DONE && saved?.canOpen == true
    val isFailed: Boolean get() = phase == DownloadPhase.FAILED

    /** 0f..1f 的进度；未知总长时返回 null（UI 用不确定进度条）。 */
    val fraction: Float?
        get() = DownloadFormat.fraction(bytesReceived, bytesTotal)

    /** 通知栏与按钮上的百分比文案，如「42%」。 */
    val percentText: String get() = DownloadFormat.percentText(bytesReceived, bytesTotal)

    /** 右侧胶囊文案，如「1.2 MB / 3.4 MB」。 */
    val sizeText: String get() = DownloadFormat.sizeProgressText(bytesReceived, bytesTotal)
}

/** 下载相关的纯函数集合（格式化、文件名清洗、进度换算）。 */
object DownloadFormat {

    fun fraction(received: Long, total: Long): Float? {
        if (total <= 0L) return null
        if (received <= 0L) return 0f
        return (received.toDouble() / total.toDouble()).coerceIn(0.0, 1.0).toFloat()
    }

    fun percent(received: Long, total: Long): Int? {
        val f = fraction(received, total) ?: return null
        return (f * 100f).toInt().coerceIn(0, 100)
    }

    fun percentText(received: Long, total: Long): String {
        val p = percent(received, total)
        return if (p == null) "下载中…" else "$p%"
    }

    fun sizeProgressText(received: Long, total: Long): String =
        if (total > 0L) "${formatBytes(received)} / ${formatBytes(total)}" else formatBytes(received)

    fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    /** 清洗为可在 FAT/SAF/MediaStore 上通用的文件名。 */
    fun sanitizeFileName(raw: String, fallback: String = "download.bin"): String {
        val cleaned = raw.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
            .replace(Regex("_+"), "_")
            .trimStart('_', '.', ' ')
            .trimEnd('.', ' ')
        return cleaned.ifBlank { fallback }
    }

    /** 在重名时插入 `_1` / `_2` 等后缀，保留原扩展名。 */
    fun withSuffix(fileName: String, suffix: String): String {
        if (suffix.isBlank()) return fileName
        val dot = fileName.lastIndexOf('.')
        return if (dot > 0) {
            "${fileName.substring(0, dot)}_$suffix${fileName.substring(dot)}"
        } else {
            "${fileName}_$suffix"
        }
    }

    fun extensionOf(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        return if (dot > 0 && dot + 1 < fileName.length) fileName.substring(dot + 1).lowercase() else ""
    }

    /** 缺少扩展名时按 MIME 补齐，保证打开方能识别。 */
    fun ensureExtension(fileName: String, mimeType: String): String {
        if (extensionOf(fileName).isNotBlank()) return fileName
        val ext = when (mimeType.substringBefore(';').trim().lowercase()) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            "image/bmp" -> "bmp"
            "image/heic" -> "heic"
            "image/svg+xml" -> "svg"
            "application/pdf" -> "pdf"
            "application/zip" -> "zip"
            "application/json" -> "json"
            "application/x-tar" -> "tar"
            "application/gzip" -> "gz"
            "application/vnd.android.package-archive" -> "apk"
            "application/msword" -> "doc"
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
            "application/vnd.ms-excel" -> "xls"
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx"
            "application/vnd.ms-powerpoint" -> "ppt"
            "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> "pptx"
            "video/mp4" -> "mp4"
            "video/quicktime" -> "mov"
            "video/webm" -> "webm"
            "audio/mpeg" -> "mp3"
            "audio/wav" -> "wav"
            "text/markdown" -> "md"
            "text/plain" -> "txt"
            "text/html" -> "html"
            "text/csv" -> "csv"
            else -> ""
        }
        return if (ext.isBlank()) fileName else "$fileName.$ext"
    }

    /**
     * 外部查看器 MIME 的纯逻辑部分：优先修正常见扩展名，其次采用服务端明确提示。
     * 返回空串时由 Android 的 MimeTypeMap 继续识别图片、PDF 等系统已知类型。
     */
    fun viewMime(fileName: String, hint: String = ""): String {
        VIEW_MIME_OVERRIDES[extensionOf(fileName)]?.let { return it }
        return hint.substringBefore(';').trim()
            .takeIf { it.isNotBlank() && it != "application/octet-stream" }
            .orEmpty()
    }

    private val VIEW_MIME_OVERRIDES: Map<String, String> = mapOf(
        "md" to "text/plain",
        "markdown" to "text/plain",
        "kt" to "text/plain",
        "kts" to "text/plain",
        "java" to "text/plain",
        "ts" to "text/plain",
        "tsx" to "text/plain",
        "js" to "text/plain",
        "jsx" to "text/plain",
        "py" to "text/plain",
        "rs" to "text/plain",
        "go" to "text/plain",
        "c" to "text/plain",
        "cpp" to "text/plain",
        "h" to "text/plain",
        "hpp" to "text/plain",
        "sh" to "text/plain",
        "sql" to "text/plain",
        "yaml" to "text/plain",
        "yml" to "text/plain",
        "toml" to "text/plain",
        "ini" to "text/plain",
        "log" to "text/plain",
        "json" to "application/json",
        "xml" to "application/xml",
        "csv" to "text/csv",
        "html" to "text/html",
        "htm" to "text/html",
        "zip" to "application/zip",
        "apk" to "application/vnd.android.package-archive",
    )

    fun isImage(mimeType: String, fileName: String): Boolean =
        mimeType.startsWith("image/", ignoreCase = true) ||
            extensionOf(fileName) in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif", "svg")
}
