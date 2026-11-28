package com.dsh.remote.ui

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 崩溃日志落盘器：把未捕获异常的完整堆栈写到 files/crash/，便于冒烟测试闪退后直接读取。
 * 只写本地应用私有目录，不影响运行。每次崩溃一个文件，保留最近 10 个。
 */
internal object CrashLogger {
    private const val DIR = "crash"

    fun install(appContext: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val dir = File(appContext.filesDir, DIR)
                dir.mkdirs()
                val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.getDefault()).format(Date())
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                File(dir, "crash-$ts.txt").writeText(
                    "thread=${thread.name}\ntime=$ts\n\n${sw.toString()}"
                )
                // 只保留最近 10 个
                dir.listFiles()
                    ?.filter { it.name.startsWith("crash-") }
                    ?.sortedByDescending { it.lastModified() }
                    ?.drop(10)
                    ?.forEach { it.delete() }
            } catch (_: Throwable) {
            } finally {
                // 仍然交给系统默认处理，保证崩溃行为不变
                previous?.uncaughtException(thread, throwable)
            }
        }
    }
}
