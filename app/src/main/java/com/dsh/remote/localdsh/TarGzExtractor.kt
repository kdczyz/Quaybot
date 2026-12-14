package com.dsh.remote.localdsh

import android.system.Os
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * 零第三方依赖、适配 Android 沙箱环境的 `.tar.gz` 流式解压器（用于 Ubuntu Base RootFS 与 Node.js 发行包）。
 *
 * 完整支持：
 * - POSIX USTAR（`prefix` + `name`）、GNU LongName (`'L'` / `'K'`)、PAX 扩展头 (`'x'`：`path` / `linkpath` / `size`)；
 * - 严格防目录穿越（Tar Slip 校验）；
 * - 跳过 char/block device 和 FIFO（非 root 无法 mknod，运行时由 PRoot `-b /dev` 接管）；
 * - 使用 `Os.symlink` 还原符号链接，遇到硬链接优先 `Os.link`，若被 Android 沙箱禁止则自动降级为内容复制；
 * - 还原 POSIX 权限位（保留可执行位 `+x`，同时确保目录对当前 UID 至少有 `0700` 可写，避免只读目录阻断后续解压）；
 * - 支持 `stripComponents`（如 Node.js tarball 剥离顶层 `node-v24.x-linux-arm64/` 目录）。
 */
object TarGzExtractor {

    private const val BLOCK_SIZE = 512

    suspend fun extract(
        archiveFile: File,
        destDir: File,
        stripComponents: Int = 0,
        onProgress: (entriesExtracted: Int, bytesWritten: Long) -> Unit = { _, _ -> },
    ) {
        destDir.mkdirs()
        val canonicalDest = destDir.canonicalFile
        val deferredHardLinks = mutableListOf<Pair<File, File>>()
        val deferredDirModes = mutableListOf<Pair<File, Int>>()
        var entryCount = 0
        var writtenBytes = 0L
        val header = ByteArray(BLOCK_SIZE)
        val buffer = ByteArray(64 * 1024)

        var pendingLongName: String? = null
        var pendingLongLink: String? = null
        var pendingPaxPath: String? = null
        var pendingPaxLink: String? = null
        var pendingPaxSize: Long? = null

        FileInputStream(archiveFile).use { fis ->
            BufferedInputStream(fis, 64 * 1024).use { bis ->
                GZIPInputStream(bis, 64 * 1024).use { gzis ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = readFully(gzis, header, 0, BLOCK_SIZE)
                        if (read < BLOCK_SIZE) break
                        if (isAllZero(header)) break

                        val rawName = parseCString(header, 0, 100)
                        val mode = parseOctal(header, 100, 8).toInt()
                        var size = parseSize(header, 124, 12)
                        val typeFlag = header[156].toInt().toChar()
                        val rawLinkName = parseCString(header, 157, 100)
                        val prefix = parseCString(header, 345, 155)
                        val ustarName = if (prefix.isNotEmpty()) "$prefix/$rawName" else rawName

                        val padding = ((BLOCK_SIZE - (size % BLOCK_SIZE)) % BLOCK_SIZE).toInt()

                        when (typeFlag) {
                            'L' -> {
                                pendingLongName = readTextPayload(gzis, size).trimEnd('\u0000')
                                skipFully(gzis, padding.toLong())
                                continue
                            }
                            'K' -> {
                                pendingLongLink = readTextPayload(gzis, size).trimEnd('\u0000')
                                skipFully(gzis, padding.toLong())
                                continue
                            }
                            'x' -> {
                                val paxText = readTextPayload(gzis, size)
                                skipFully(gzis, padding.toLong())
                                val pax = parsePaxHeaders(paxText)
                                pax["path"]?.let { pendingPaxPath = it }
                                pax["linkpath"]?.let { pendingPaxLink = it }
                                pax["size"]?.toLongOrNull()?.let { pendingPaxSize = it }
                                continue
                            }
                            'g' -> {
                                // PAX 全局扩展头：忽略并跳过负载
                                skipFully(gzis, size + padding)
                                continue
                            }
                        }

                        val effectiveName = pendingPaxPath ?: pendingLongName ?: ustarName
                        val effectiveLink = pendingPaxLink ?: pendingLongLink ?: rawLinkName
                        if (pendingPaxSize != null) {
                            size = pendingPaxSize!!
                        }
                        val effectivePadding = ((BLOCK_SIZE - (size % BLOCK_SIZE)) % BLOCK_SIZE).toInt()
                        pendingLongName = null
                        pendingLongLink = null
                        pendingPaxPath = null
                        pendingPaxLink = null
                        pendingPaxSize = null

                        val relPath = normalizeEntryPath(effectiveName, stripComponents)
                        if (relPath == null) {
                            skipFully(gzis, size + effectivePadding)
                            continue
                        }

                        val targetFile = resolveSafeChild(canonicalDest, relPath)
                        when (typeFlag) {
                            '3', '4', '6' -> {
                                // char / block / FIFO 设备节点：跳过
                                skipFully(gzis, size + effectivePadding)
                            }
                            '5' -> {
                                skipFully(gzis, size + effectivePadding)
                                if (targetFile.exists() && !targetFile.isDirectory) {
                                    targetFile.delete()
                                }
                                targetFile.mkdirs()
                                safeChmod(targetFile, (mode and 0x1FF) or 0x1C0)
                                if ((mode and 0x1FF) != 0) {
                                    deferredDirModes += targetFile to (mode and 0x1FF)
                                }
                            }
                            '2' -> {
                                skipFully(gzis, size + effectivePadding)
                                targetFile.parentFile?.mkdirs()
                                deleteExisting(targetFile)
                                safeSymlink(effectiveLink, targetFile)
                            }
                            '1' -> {
                                skipFully(gzis, size + effectivePadding)
                                val linkRel = normalizeEntryPath(effectiveLink, stripComponents)
                                if (linkRel != null) {
                                    val linkTarget = resolveSafeChild(canonicalDest, linkRel)
                                    targetFile.parentFile?.mkdirs()
                                    deleteExisting(targetFile)
                                    if (linkTarget.exists()) {
                                        linkOrCopy(linkTarget, targetFile)
                                    } else {
                                        deferredHardLinks += linkTarget to targetFile
                                    }
                                }
                            }
                            '0', '\u0000' -> {
                                targetFile.parentFile?.mkdirs()
                                deleteExisting(targetFile)
                                var remaining = size
                                FileOutputStream(targetFile).use { fos ->
                                    while (remaining > 0) {
                                        val toRead = minOf(remaining, buffer.size.toLong()).toInt()
                                        val n = gzis.read(buffer, 0, toRead)
                                        if (n <= 0) throw IOException("压缩包意外截断: $effectiveName")
                                        fos.write(buffer, 0, n)
                                        remaining -= n
                                        writtenBytes += n
                                    }
                                }
                                skipFully(gzis, effectivePadding.toLong())
                                val fileMode = mode and 0x1FF
                                if (fileMode != 0) {
                                    safeChmod(targetFile, fileMode or 0x100)
                                }
                            }
                            else -> {
                                skipFully(gzis, size + effectivePadding)
                            }
                        }

                        entryCount++
                        if (entryCount % 120 == 0) {
                            onProgress(entryCount, writtenBytes)
                        }
                    }
                }
            }
        }

        for ((src, dst) in deferredHardLinks) {
            if (src.exists()) {
                dst.parentFile?.mkdirs()
                deleteExisting(dst)
                linkOrCopy(src, dst)
            }
        }

        deferredDirModes
            .sortedByDescending { it.first.path.length }
            .forEach { (dir, mode) ->
                if (dir.isDirectory) {
                    safeChmod(dir, mode or 0x1C0)
                }
            }

        onProgress(entryCount, writtenBytes)
    }

    internal fun normalizeEntryPath(rawName: String, stripComponents: Int): String? {
        val parts = rawName
            .replace('\\', '/')
            .trimStart('/')
            .split('/')
            .filter { it.isNotEmpty() && it != "." }
        if (parts.any { it == ".." }) {
            throw IOException("检测到非法压缩包路径（目录穿越）: $rawName")
        }
        if (parts.size <= stripComponents) return null
        return parts.drop(stripComponents).joinToString("/")
    }

    internal fun resolveSafeChild(canonicalDest: File, relPath: String): File {
        val candidate = File(canonicalDest, relPath)
        val normalized = candidate.toPath().normalize()
        val destPath = canonicalDest.toPath().normalize()
        if (!normalized.startsWith(destPath)) {
            throw IOException("压缩包条目越界: $relPath")
        }
        return candidate
    }

    internal fun parsePaxHeaders(text: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        val bytes = text.toByteArray(Charsets.UTF_8)
        var pos = 0
        while (pos < bytes.size) {
            var sp = pos
            while (sp < bytes.size && bytes[sp] != ' '.code.toByte()) sp++
            if (sp >= bytes.size) break
            val len = String(bytes, pos, sp - pos, Charsets.US_ASCII).trim().toIntOrNull() ?: break
            if (len <= 0 || pos + len > bytes.size) break
            val rec = String(bytes, sp + 1, pos + len - sp - 1, Charsets.UTF_8).trimEnd('\n')
            val eq = rec.indexOf('=')
            if (eq > 0) {
                out[rec.substring(0, eq)] = rec.substring(eq + 1)
            }
            pos += len
        }
        return out
    }

    private fun parseCString(buf: ByteArray, offset: Int, length: Int): String {
        var end = offset
        val max = offset + length
        while (end < max && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset, Charsets.UTF_8)
    }

    private fun parseOctal(buf: ByteArray, offset: Int, length: Int): Long {
        var result = 0L
        val end = offset + length
        var i = offset
        while (i < end && (buf[i] == ' '.code.toByte() || buf[i] == 0.toByte())) i++
        while (i < end) {
            val b = buf[i]
            if (b == 0.toByte() || b == ' '.code.toByte()) break
            if (b in '0'.code.toByte()..'7'.code.toByte()) {
                result = (result shl 3) or (b - '0'.code.toByte()).toLong()
            }
            i++
        }
        return result
    }

    private fun parseSize(buf: ByteArray, offset: Int, length: Int): Long {
        // GNU base-256 编码（最高位 0x80）用于超大文件
        if ((buf[offset].toInt() and 0x80) != 0) {
            var result = 0L
            for (i in 1 until length) {
                result = (result shl 8) or (buf[offset + i].toInt() and 0xFF).toLong()
            }
            return result
        }
        return parseOctal(buf, offset, length)
    }

    private fun isAllZero(buf: ByteArray): Boolean {
        for (b in buf) if (b != 0.toByte()) return false
        return true
    }

    private fun readFully(ins: InputStream, buf: ByteArray, off: Int, len: Int): Int {
        var total = 0
        while (total < len) {
            val n = ins.read(buf, off + total, len - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun readTextPayload(ins: InputStream, size: Long): String {
        if (size <= 0L) return ""
        val bytes = ByteArray(size.toInt())
        readFully(ins, bytes, 0, bytes.size)
        return String(bytes, Charsets.UTF_8)
    }

    private fun skipFully(ins: InputStream, count: Long) {
        var rem = count
        val scratch = ByteArray(4096)
        while (rem > 0) {
            val skipped = ins.skip(rem)
            if (skipped > 0) {
                rem -= skipped
            } else {
                val n = ins.read(scratch, 0, minOf(rem, scratch.size.toLong()).toInt())
                if (n <= 0) break
                rem -= n
            }
        }
    }

    private fun deleteExisting(file: File) {
        if (file.isDirectory && !isSymlink(file)) {
            file.deleteRecursively()
        } else {
            runCatching { Os.remove(file.absolutePath) }.onFailure { file.delete() }
        }
    }

    private fun isSymlink(file: File): Boolean = runCatching {
        val st = Os.lstat(file.absolutePath)
        (st.st_mode and 0xF000) == 0xA000
    }.getOrDefault(false)

    private fun safeSymlink(target: String, linkFile: File) {
        runCatching {
            Os.symlink(target, linkFile.absolutePath)
        }.onFailure {
            runCatching {
                java.nio.file.Files.createSymbolicLink(linkFile.toPath(), java.nio.file.Path.of(target))
            }
        }
    }

    private fun linkOrCopy(src: File, dst: File) {
        val linked = runCatching {
            Os.link(src.absolutePath, dst.absolutePath)
            true
        }.getOrDefault(false)
        if (!linked) {
            src.copyTo(dst, overwrite = true)
            runCatching {
                val st = Os.stat(src.absolutePath)
                safeChmod(dst, (st.st_mode and 0x1FF) or 0x100)
            }
        }
    }

    private fun safeChmod(file: File, mode: Int) {
        runCatching {
            Os.chmod(file.absolutePath, mode)
        }.onFailure {
            if ((mode and 0x49) != 0) file.setExecutable(true, false)
            if ((mode and 0x92) != 0) file.setWritable(true, true)
            file.setReadable(true, false)
        }
    }
}
