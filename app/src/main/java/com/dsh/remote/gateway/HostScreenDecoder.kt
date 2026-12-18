package com.dsh.remote.gateway

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.view.Surface
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 物理主屏幕 MediaCodec 硬件/软件解码器（支持 H.265 / H.264 / VP9 / VP8），
 * 直接将输出帧渲染到 TextureView 提供的 [Surface]，并在解码异常时通过回调触发服务端熔断降级。
 */
internal class HostScreenDecoder(
    private val onDecodeError: (profile: String, unsupported: Boolean, reason: String) -> Unit,
    private val onNeedKeyframe: () -> Unit,
) {
    private val lock = Any()
    private val released = AtomicBoolean(false)

    @Volatile private var codec: MediaCodec? = null
    @Volatile private var currentSurface: Surface? = null
    @Volatile private var currentProfile: String = ""
    @Volatile private var currentCodecName: String = ""
    @Volatile private var currentWidth: Int = 0
    @Volatile private var currentHeight: Int = 0
    @Volatile private var waitingForKeyframe: Boolean = true
    @Volatile private var consecutiveFailures: Int = 0
    private var pendingKeyframeData: ByteArray? = null
    private var pendingKeyframePtsMs: Long = 0L

    companion object {
        @Volatile private var cachedProfiles: List<String>? = null
        private val MIME_BY_CODEC = mapOf(
            "h265" to MediaFormat.MIMETYPE_VIDEO_HEVC,
            "h264" to MediaFormat.MIMETYPE_VIDEO_AVC,
            "vp9" to MediaFormat.MIMETYPE_VIDEO_VP9,
            "vp8" to MediaFormat.MIMETYPE_VIDEO_VP8,
        )

        private fun isSoftwareCodec(info: MediaCodecInfo): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                return !info.isHardwareAccelerated
            }
            val n = info.name.lowercase()
            return n.startsWith("omx.google.") ||
                n.startsWith("c2.android.") ||
                n.contains(".sw.") ||
                n.contains("ffmpeg")
        }

        /**
         * 动态探测设备当前可用的硬解/软解档位，按优先级返回给服务端做能力交集协商。
         */
        fun probeSupportedProfiles(): List<String> {
            cachedProfiles?.let { return it }
            val all = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            val hwSet = linkedSetOf<String>()
            val swSet = linkedSetOf<String>()
            for (info in all) {
                if (info.isEncoder) continue
                for ((shortName, mime) in MIME_BY_CODEC) {
                    if (info.supportedTypes.any { it.equals(mime, ignoreCase = true) }) {
                        if (isSoftwareCodec(info)) swSet.add("${shortName}_sw")
                        else hwSet.add("${shortName}_hw")
                    }
                }
            }
            val priority = listOf(
                "h265_hw", "h264_hw", "vp9_hw", "vp8_hw",
                "h264_sw", "vp8_sw", "vp9_sw", "h265_sw",
            )
            val result = priority.filter { it in hwSet || it in swSet }
            val finalResult = result.ifEmpty { listOf("h264_sw", "vp8_sw") }
            cachedProfiles = finalResult
            return finalResult
        }
    }

    fun attachSurface(surface: Surface?) {
        val replayData: ByteArray?
        val replayPts: Long
        var needKf = false
        synchronized(lock) {
            if (currentSurface === surface) return
            currentSurface = surface
            if (surface == null) {
                stopCodecLocked()
                return
            }
            if (currentCodecName.isNotEmpty() && currentWidth > 0 && currentHeight > 0) {
                reconfigureLocked(currentProfile, currentCodecName, currentWidth, currentHeight)
                replayData = pendingKeyframeData
                replayPts = pendingKeyframePtsMs
                needKf = true
            } else {
                replayData = null
                replayPts = 0L
            }
        }
        if (replayData != null) {
            submitFrame(replayData, replayPts, isKeyframe = true)
        }
        if (needKf) {
            onNeedKeyframe()
        }
    }

    fun detachSurface(surface: Surface) {
        synchronized(lock) {
            if (currentSurface !== surface) return
            currentSurface = null
            stopCodecLocked()
        }
    }

    fun configure(profile: String, codecName: String, width: Int, height: Int) {
        synchronized(lock) {
            if (released.get()) return
            currentProfile = profile
            currentCodecName = codecName
            currentWidth = width.coerceAtLeast(2)
            currentHeight = height.coerceAtLeast(2)
            waitingForKeyframe = true
            consecutiveFailures = 0
            pendingKeyframeData = null
            if (currentSurface != null) {
                reconfigureLocked(profile, codecName, currentWidth, currentHeight)
            }
        }
    }

    private fun reconfigureLocked(profile: String, codecName: String, width: Int, height: Int) {
        stopCodecLocked()
        val surface = currentSurface ?: return
        val mime = MIME_BY_CODEC[codecName.lowercase()] ?: run {
            onDecodeError(profile, true, "Unsupported mime for $codecName")
            return
        }
        try {
            val fmt = MediaFormat.createVideoFormat(mime, width, height).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
            }
            val mc = MediaCodec.createDecoderByType(mime)
            mc.configure(fmt, surface, null, 0)
            mc.start()
            codec = mc
            waitingForKeyframe = true
        } catch (t: Throwable) {
            stopCodecLocked()
            onDecodeError(profile, true, t.message ?: "MediaCodec configure failed")
        }
    }

    fun submitFrame(data: ByteArray, ptsMs: Long, isKeyframe: Boolean) {
        if (released.get() || data.isEmpty()) return
        synchronized(lock) {
            if (isKeyframe) {
                pendingKeyframeData = data
                pendingKeyframePtsMs = ptsMs
            }
            val mc = codec ?: return
            if (waitingForKeyframe && !isKeyframe) return
            if (isKeyframe) waitingForKeyframe = false

            try {
                val inIdx = mc.dequeueInputBuffer(8_000L)
                if (inIdx >= 0) {
                    val buf = mc.getInputBuffer(inIdx)
                    if (buf != null) {
                        buf.clear()
                        val toCopy = data.size.coerceAtMost(buf.remaining())
                        buf.put(data, 0, toCopy)
                        val flags = if (isKeyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                        mc.queueInputBuffer(inIdx, 0, toCopy, ptsMs * 1000L, flags)
                    }
                } else {
                    if (!isKeyframe) {
                        waitingForKeyframe = true
                        onNeedKeyframe()
                    }
                    return
                }

                val info = MediaCodec.BufferInfo()
                var rendered = 0

                fun drainOutput(waitUs: Long, attempts: Int): Int {
                    var produced = 0
                    var remaining = attempts
                    var wait = waitUs
                    var safety = 16
                    while (remaining > 0 && safety-- > 0) {
                        val outIdx = mc.dequeueOutputBuffer(info, wait)
                        when {
                            outIdx >= 0 -> {
                                mc.releaseOutputBuffer(outIdx, true)
                                produced += 1
                                // 只要还有输出就继续排空，避免一帧输出被留到下一次 submitFrame 才显示
                                remaining = attempts
                                wait = 0L
                            }
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                wait = if (waitUs > 0) minOf(waitUs, 5_000L) else 0L
                            }
                            outIdx == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                            else -> remaining -= 1
                        }
                    }
                    return produced
                }

                // 先排空上一帧遗留的输出（如果解码器已经就绪，立即上屏）
                rendered += drainOutput(0L, 1)

                // 再等本帧输出：非关键帧也必须等待一小段时间并排空，不能只试 0ms 就退出。
                // 否则静态桌面只来一帧时，窗口关闭等变化要等下一次输入触发新帧才显示，
                // 表现为「点击后没反应，再点别处才执行上一次点击」。
                rendered += drainOutput(
                    waitUs = if (isKeyframe) 12_000L else 6_000L,
                    attempts = if (isKeyframe) 4 else 3,
                )
                if (rendered > 0) consecutiveFailures = 0
            } catch (t: Throwable) {
                consecutiveFailures += 1
                waitingForKeyframe = true
                if (consecutiveFailures >= 3) {
                    val prof = currentProfile.ifEmpty { currentCodecName }
                    stopCodecLocked()
                    onDecodeError(prof, false, t.message ?: "MediaCodec decode failed")
                } else {
                    onNeedKeyframe()
                }
            }
        }
    }

    private fun stopCodecLocked() {
        val old = codec ?: return
        codec = null
        runCatching { old.stop() }
        runCatching { old.release() }
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        synchronized(lock) {
            currentSurface = null
            stopCodecLocked()
        }
    }
}
