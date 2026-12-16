package com.dsh.remote.botscreen

import android.graphics.Bitmap
import android.os.Build
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 与 `botscreen/streamer.py` 及客户端 `ScreenTileStream.kt (Dsh1)` 字节级兼容的增量瓦片编码器。
 *
 * 二进制协议：
 * ```
 * "DSH1" (4B) | uint32 LE headerLen (4B) | header JSON (UTF-8) | tile 负载顺序拼接
 * header: {"type":"frame","seq":N,"full":bool,"w":W,"h":H,"mime":"image/webp","ts":ms,"tiles":[{"x":..,"y":..,"w":..,"h":..,"o":..,"l":..}]}
 * ```
 * 空闲心跳帧：`"DSHK" + 0x00000000`（8 字节）。
 *
 * 内存优化：
 * - 跨帧复用单个 `prevPixels: IntArray` 与 `curPixels: IntArray`，避免高频大数组分配引发 GC 抖动；
 * - 静止画面 diff 返回空列表，零编码、零流量；
 * - 相邻脏瓦片按行合并（run-length span），减少 libwebp 初始化次数。
 */
class Dsh1TileEncoder(
    private val tileSize: Int = BotScreenConfig.TILE_SIZE,
    private val fullDirtyRatio: Double = BotScreenConfig.FULL_DIRTY_RATIO,
    private val compressor: TileCompressor = AndroidBitmapTileCompressor,
) {
    interface TileCompressor {
        fun encodeRect(
            pixels: IntArray,
            stride: Int,
            x: Int,
            y: Int,
            w: Int,
            h: Int,
            format: String,
            quality: Int,
        ): ByteArray
    }

    @Serializable
    data class TileRect(
        val x: Int,
        val y: Int,
        val w: Int,
        val h: Int,
        val o: Int,
        val l: Int,
    )

    @Serializable
    data class FrameHeader(
        val type: String = "frame",
        val seq: Long,
        val full: Boolean,
        val w: Int,
        val h: Int,
        val mime: String,
        val ts: Long,
        val tiles: List<TileRect>,
    )

    data class EncodedPacket(
        val seq: Long,
        val full: Boolean,
        val width: Int,
        val height: Int,
        val mime: String,
        val dirtyTileCount: Int,
        val dsh1Bytes: ByteArray,
    )

    private val json = Json { encodeDefaults = true }
    private var seq: Long = 0L
    private var prevWidth: Int = 0
    private var prevHeight: Int = 0
    private var prevPixels: IntArray? = null
    private var curPixels: IntArray? = null

    @Synchronized
    fun reset() {
        prevPixels = null
        prevWidth = 0
        prevHeight = 0
    }

    /**
     * 编码一张 [Bitmap]：
     * - 当画面与上一帧完全一致且 `forceFull == false` 时返回 `null`（静止零发包）；
     * - 当尺寸变化、首次编码、`forceFull == true` 或脏块比例 >= `fullDirtyRatio` 时，按 4 条横向带输出全帧。
     */
    @Synchronized
    fun encodeBitmap(
        bitmap: Bitmap,
        format: String = "webp",
        qualityMode: String = BotScreenConfig.DEFAULT_QUALITY_MODE,
        forceFull: Boolean = false,
    ): EncodedPacket? {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return null
        val needed = w * h
        var cur = curPixels
        if (cur == null || cur.size != needed) {
            cur = IntArray(needed)
            curPixels = cur
        }
        bitmap.getPixels(cur, 0, w, 0, 0, w, h)
        return encodePixels(cur, w, h, format, qualityMode, forceFull)
    }

    /** 直接对 ARGB_8888 像素数组进行 32×32 脏块检测与 DSH1 组帧（纯 JVM 单元测试可直接调用）。 */
    @Synchronized
    fun encodePixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        format: String = "webp",
        qualityMode: String = BotScreenConfig.DEFAULT_QUALITY_MODE,
        forceFull: Boolean = false,
    ): EncodedPacket? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        val normalizedFmt = if (format.equals("jpeg", ignoreCase = true) || format.equals("jpg", ignoreCase = true)) {
            "jpeg"
        } else {
            "webp"
        }
        val mime = if (normalizedFmt == "jpeg") "image/jpeg" else "image/webp"
        val prev = prevPixels
        val sizeChanged = prev == null || prevWidth != width || prevHeight != height || prev.size != width * height

        val dirtyRects: List<RectI>
        val isFull: Boolean
        if (forceFull || sizeChanged) {
            isFull = true
            dirtyRects = splitFullBands(width, height, bands = 4)
        } else {
            val diff = computeDirtyMergedRects(prev!!, pixels, width, height, tileSize)
            if (diff.dirtyTiles == 0) {
                return null
            }
            val ratio = diff.dirtyTiles.toDouble() / diff.totalTiles.coerceAtLeast(1).toDouble()
            if (ratio >= fullDirtyRatio) {
                isFull = true
                dirtyRects = splitFullBands(width, height, bands = 4)
            } else {
                isFull = false
                dirtyRects = diff.rects
            }
        }

        // 更新上一帧缓存（复用缓冲）
        var dstPrev = prevPixels
        if (dstPrev == null || dstPrev.size != width * height) {
            dstPrev = IntArray(width * height)
            prevPixels = dstPrev
        }
        System.arraycopy(pixels, 0, dstPrev, 0, width * height)
        prevWidth = width
        prevHeight = height

        val q = BotScreenConfig.qualityToCompression(qualityMode, isFull)
        val payloadOut = ByteArrayOutputStream(if (isFull) 32 * 1024 else 8 * 1024)
        val tileMetas = ArrayList<TileRect>(dirtyRects.size)
        for (rect in dirtyRects) {
            val encoded = compressor.encodeRect(pixels, width, rect.x, rect.y, rect.w, rect.h, normalizedFmt, q)
            val offset = payloadOut.size()
            payloadOut.write(encoded)
            tileMetas.add(TileRect(rect.x, rect.y, rect.w, rect.h, offset, encoded.size))
        }

        seq += 1L
        val header = FrameHeader(
            seq = seq,
            full = isFull,
            w = width,
            h = height,
            mime = mime,
            ts = System.currentTimeMillis(),
            tiles = tileMetas,
        )
        val headerBytes = json.encodeToString(header).toByteArray(Charsets.UTF_8)
        val payloadBytes = payloadOut.toByteArray()
        val dsh1 = buildDsh1Frame(headerBytes, payloadBytes)
        return EncodedPacket(
            seq = seq,
            full = isFull,
            width = width,
            height = height,
            mime = mime,
            dirtyTileCount = tileMetas.size,
            dsh1Bytes = dsh1,
        )
    }

    internal data class RectI(val x: Int, val y: Int, val w: Int, val h: Int)
    internal data class DiffResult(val rects: List<RectI>, val dirtyTiles: Int, val totalTiles: Int)

    internal fun splitFullBands(width: Int, height: Int, bands: Int = 4): List<RectI> {
        val n = bands.coerceIn(1, 8).coerceAtMost(height)
        val out = ArrayList<RectI>(n)
        val bandH = (height + n - 1) / n
        var y = 0
        while (y < height) {
            val h = minOf(bandH, height - y)
            out.add(RectI(0, y, width, h))
            y += h
        }
        return out
    }

    internal fun computeDirtyMergedRects(
        prev: IntArray,
        cur: IntArray,
        width: Int,
        height: Int,
        tile: Int,
    ): DiffResult {
        val cols = (width + tile - 1) / tile
        val rows = (height + tile - 1) / tile
        val total = cols * rows
        var dirtyCount = 0
        val out = ArrayList<RectI>()

        for (r in 0 until rows) {
            val y0 = r * tile
            val bh = minOf(tile, height - y0)
            var runStartCol = -1
            for (c in 0 until cols) {
                val x0 = c * tile
                val bw = minOf(tile, width - x0)
                val changed = isTileChanged(prev, cur, width, x0, y0, bw, bh)
                if (changed) {
                    dirtyCount += 1
                    if (runStartCol < 0) runStartCol = c
                } else if (runStartCol >= 0) {
                    val rx = runStartCol * tile
                    val rw = minOf(c * tile - rx, width - rx)
                    out.add(RectI(rx, y0, rw, bh))
                    runStartCol = -1
                }
            }
            if (runStartCol >= 0) {
                val rx = runStartCol * tile
                val rw = width - rx
                out.add(RectI(rx, y0, rw, bh))
            }
        }
        return DiffResult(out, dirtyCount, total)
    }

    private fun isTileChanged(
        prev: IntArray,
        cur: IntArray,
        stride: Int,
        x0: Int,
        y0: Int,
        w: Int,
        h: Int,
    ): Boolean {
        for (dy in 0 until h) {
            val rowOff = (y0 + dy) * stride + x0
            for (dx in 0 until w) {
                val idx = rowOff + dx
                if (prev[idx] != cur[idx]) return true
            }
        }
        return false
    }

    companion object {
        val HEARTBEAT_BYTES: ByteArray = byteArrayOf(
            'D'.code.toByte(), 'S'.code.toByte(), 'H'.code.toByte(), 'K'.code.toByte(),
            0, 0, 0, 0,
        )

        fun buildDsh1Frame(headerBytes: ByteArray, payloadBytes: ByteArray): ByteArray {
            val out = ByteArray(8 + headerBytes.size + payloadBytes.size)
            out[0] = 'D'.code.toByte()
            out[1] = 'S'.code.toByte()
            out[2] = 'H'.code.toByte()
            out[3] = '1'.code.toByte()
            ByteBuffer.wrap(out, 4, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(headerBytes.size)
            System.arraycopy(headerBytes, 0, out, 8, headerBytes.size)
            System.arraycopy(payloadBytes, 0, out, 8 + headerBytes.size, payloadBytes.size)
            return out
        }

        fun encodeSingleImage(bitmap: Bitmap, format: String, quality: Int): Pair<ByteArray, String> {
            val baos = ByteArrayOutputStream(24 * 1024)
            val fmtLower = format.lowercase()
            val (compressFmt, mime) = when (fmtLower) {
                "png" -> Bitmap.CompressFormat.PNG to "image/png"
                "webp" -> webpCompressFormat() to "image/webp"
                else -> Bitmap.CompressFormat.JPEG to "image/jpeg"
            }
            bitmap.compress(compressFmt, quality.coerceIn(10, 100), baos)
            return baos.toByteArray() to mime
        }

        @Suppress("DEPRECATION")
        fun webpCompressFormat(): Bitmap.CompressFormat =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                Bitmap.CompressFormat.WEBP
            }
    }
}

object AndroidBitmapTileCompressor : Dsh1TileEncoder.TileCompressor {
    override fun encodeRect(
        pixels: IntArray,
        stride: Int,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        format: String,
        quality: Int,
    ): ByteArray {
        val sub = Bitmap.createBitmap(pixels, y * stride + x, stride, w, h, Bitmap.Config.ARGB_8888)
        return try {
            Dsh1TileEncoder.encodeSingleImage(sub, format, quality).first
        } finally {
            sub.recycle()
        }
    }
}
