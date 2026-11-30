package com.dsh.remote.download

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * 已完成下载的本地索引。
 *
 * 文件字节由 MediaStore / SAF / FileProvider 持久保存，这里只持久化它们的 content URI 与展示元数据。
 * 会话切换、Compose 重建甚至 App 进程重启后，产物卡都能恢复「已保存 · 打开」，而不依赖 ViewModel 内存。
 */
object DownloadHistoryStore {
    private const val PREF_FILE = "dsh-downloads"
    private const val KEY_HISTORY = "completed_history_v1"
    private const val MAX_RECORDS = 200

    fun load(context: Context): Map<String, DownloadTaskState> {
        val raw = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .getString(KEY_HISTORY, "")
        return DownloadHistoryCodec.decode(raw)
    }

    fun save(context: Context, task: DownloadTaskState) {
        if (!task.isFinished) return
        val merged = (load(context) + (task.key to task)).values
            .sortedByDescending { it.startedAt }
            .take(MAX_RECORDS)
            .associateBy { it.key }
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE).edit()
            .putString(KEY_HISTORY, DownloadHistoryCodec.encode(merged))
            .apply()
    }
}

/** JVM 可测的持久化边界：只接受完成且仍有可打开 URI 的任务，损坏记录不阻塞其它记录恢复。 */
internal object DownloadHistoryCodec {
    private val json = Json { ignoreUnknownKeys = true }
    private val listSerializer = ListSerializer(DownloadHistoryRecord.serializer())

    fun encode(tasks: Map<String, DownloadTaskState>): String {
        val records = tasks.values
            .filter { it.isFinished }
            .sortedBy { it.key }
            .map(DownloadHistoryRecord::fromTask)
        if (records.isEmpty()) return ""
        return json.encodeToString(listSerializer, records)
    }

    fun decode(raw: String?): Map<String, DownloadTaskState> {
        if (raw.isNullOrBlank()) return emptyMap()
        val records = runCatching { json.decodeFromString(listSerializer, raw) }.getOrElse { return emptyMap() }
        return records.mapNotNull { record ->
            runCatching { record.toTask() }.getOrNull()?.takeIf { it.isFinished }
        }.associateBy { it.key }
    }
}

@Serializable
private data class DownloadHistoryRecord(
    val key: String,
    val fileName: String,
    val bytesReceived: Long,
    val bytesTotal: Long,
    val startedAt: Long,
    val location: String,
    val uriString: String,
    val savedFileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val note: String = "",
) {
    fun toTask(): DownloadTaskState {
        val saved = SavedDownload(
            location = location,
            uriString = uriString,
            fileName = savedFileName,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            note = note,
        )
        return DownloadTaskState(
            key = key,
            fileName = fileName,
            phase = DownloadPhase.DONE,
            bytesReceived = bytesReceived,
            bytesTotal = bytesTotal,
            saved = saved,
            startedAt = startedAt,
        )
    }

    companion object {
        fun fromTask(task: DownloadTaskState): DownloadHistoryRecord {
            val saved = requireNotNull(task.saved)
            return DownloadHistoryRecord(
                key = task.key,
                fileName = task.fileName,
                bytesReceived = task.bytesReceived,
                bytesTotal = task.bytesTotal,
                startedAt = task.startedAt,
                location = saved.location,
                uriString = saved.uriString,
                savedFileName = saved.fileName,
                mimeType = saved.mimeType,
                sizeBytes = saved.sizeBytes,
                note = saved.note,
            )
        }
    }
}
