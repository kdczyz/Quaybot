package com.dsh.remote.gateway

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.InputStream

/**
 * dsh 虚拟屏的二进制增量帧（`DSH1`）解析与本地合成。
 *
 * 帧格式（服务端 `streamer.frame_bytes`）：
 * ```
 * "DSH1" | uint32 LE 头长 | header JSON | tile 负载顺序拼接
 * header: {type, seq, full, w, h, mime, ts, tiles:[{x,y,w,h,o,l}]}
 * ```
 * 心跳是 `"DSHK"` + 4 字节（长度恒 0），直接跳过。
 *
 * 相比轮询整帧 JPEG（1280×720 约 60KB/帧），这里每帧只收脏块，实测同一条流
 * 6 秒 46 帧、平均负载 2.4KB/帧——这就是「卡顿」的正解：帧率从 3fps 提到 8fps
 * 的同时带宽降到 1/17。
 */
object Dsh1 {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    data class TileMeta(
        val x: Int = 0,
        val y: Int = 0,
        val w: Int = 0,
        val h: Int = 0,
        val o: Int = 0,
        val l: Int = 0,
    )

    @Serializable
    data class Header(
        val type: String = "",
        val seq: Long = 0,
        val full: Boolean = false,
        val w: Int = 0,
        val h: Int = 0,
        val mime: String = "",
        val ts: Long = 0,
        val tiles: List<TileMeta> = emptyList(),
    )

    /** 一帧解好的画面：full=true 表示整屏重建，tiles 是已自绘的目标矩形。 */
    class Frame(
        val full: Boolean,
        val width: Int,
        val height: Int,
        val tiles: List<Pair<TileMeta, Bitmap>>,
    )

    sealed class ReadResult {
        object Heartbeat : ReadResult()
        class FrameReady(val frame: Frame) : ReadResult()
        object Ended : ReadResult()
    }

    private fun readFully(input: InputStream, buf: ByteArray): Boolean {
        var read = 0
        while (read < buf.size) {
            val n = input.read(buf, read, buf.size - read)
            if (n < 0) return false
            read += n
        }
        return true
    }

    private fun readLe32(buf: ByteArray): Int =
        (buf[0].toInt() and 0xFF) or
            ((buf[1].toInt() and 0xFF) shl 8) or
            ((buf[2].toInt() and 0xFF) shl 16) or
            ((buf[3].toInt() and 0xFF) shl 24)

    fun read(input: InputStream, options: BitmapFactory.Options): ReadResult {
        val magic = ByteArray(4)
        if (!readFully(input, magic)) return ReadResult.Ended
        val tag = String(magic, Charsets.US_ASCII)
        if (tag == "DSHK") {
            val pad = ByteArray(4)
            if (!readFully(input, pad)) return ReadResult.Ended
            return ReadResult.Heartbeat
        }
        if (tag != "DSH1") return ReadResult.Ended

        val lenBuf = ByteArray(4)
        if (!readFully(input, lenBuf)) return ReadResult.Ended
        val headerLen = readLe32(lenBuf)
        if (headerLen <= 0 || headerLen > 1 shl 20) return ReadResult.Ended

        val headerBytes = ByteArray(headerLen)
        if (!readFully(input, headerBytes)) return ReadResult.Ended
        val header = runCatching {
            json.decodeFromString(Header.serializer(), String(headerBytes, Charsets.UTF_8))
        }.getOrNull() ?: return ReadResult.Ended

        val payloadLen = header.tiles.sumOf { it.l }
        if (payloadLen < 0 || payloadLen > 32 shl 20) return ReadResult.Ended
        val payload = ByteArray(payloadLen)
        if (payloadLen > 0 && !readFully(input, payload)) return ReadResult.Ended

        val decoded = ArrayList<Pair<TileMeta, Bitmap>>(header.tiles.size)
        for (meta in header.tiles) {
            if (meta.l <= 0 || meta.o < 0 || meta.o + meta.l > payload.size) continue
            val bmp = runCatching {
                BitmapFactory.decodeByteArray(payload, meta.o, meta.l, options)
            }.getOrNull() ?: continue
            decoded.add(meta to bmp)
        }
        return ReadResult.FrameReady(
            Frame(
                full = header.full,
                width = header.w,
                height = header.h,
                tiles = decoded,
            ),
        )
    }

    /**
     * 本地合成器：两张同尺寸画布交替写入，交给 UI 显示的那张不会再被改写，
     * 避免「一边画一边显示」的撕裂，也不用每帧新分配 3.5MB。
     */
    class Compositor(width: Int, height: Int) {
        private val canvas = Canvas()
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private var buffers = arrayOf(
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888),
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888),
        )
        private var writeIndex = 0
        private var sizeW = width
        private var sizeH = height

        fun ensureSize(width: Int, height: Int) {
            if (width == sizeW && height == sizeH) return
            buffers.forEach { if (!it.isRecycled) it.recycle() }
            buffers = arrayOf(
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888),
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888),
            )
            sizeW = width
            sizeH = height
        }

        fun compose(frame: Frame): Bitmap {
            ensureSize(
                frame.width.coerceAtLeast(1),
                frame.height.coerceAtLeast(1),
            )
            val target = buffers[writeIndex]
            val prev = buffers[1 - writeIndex]
            canvas.setBitmap(target)
            if (!frame.full && !prev.isRecycled) {
                // 脏块帧必须继承上一帧的完整画面：只画本帧脏块会得到「黑底 + 几块新内容」，
                // 其余区域全黑——这正是「首帧之后画面残缺/发糊」的根因。
                canvas.drawBitmap(prev, 0f, 0f, null)
            } else {
                canvas.drawColor(Color.BLACK, PorterDuff.Mode.SRC)
            }
            for ((meta, bmp) in frame.tiles) {
                if (bmp.isRecycled) continue
                canvas.drawBitmap(
                    bmp,
                    null,
                    Rect(meta.x, meta.y, meta.x + meta.w, meta.y + meta.h),
                    paint,
                )
                bmp.recycle()
            }
            writeIndex = 1 - writeIndex
            return target
        }
    }
}