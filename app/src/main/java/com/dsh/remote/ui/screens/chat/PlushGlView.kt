package com.dsh.remote.ui.screens.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.view.TextureView
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Image-bot 原生毛绒渲染（WebGL2 fluffy）的 Android GLES3 移植：
 * 实体底层 + 多层抬起的毛壳 + 单根弯曲毛丝，共用同一套模型空间毛流场（3D 噪声 + 纤维贴图 + 染料渐变）。
 * 网格由 Image-bot `buildMesh()` 在构建期生成（assets/avatar_fluffy/<id>.bin），运行时只上传 GPU 并绘制。
 */
internal class PlushGlView(context: Context) : TextureView(context), TextureView.SurfaceTextureListener {
    private val renderer = PlushRenderer(context.applicationContext)
    private val thread = android.os.HandlerThread("plush-gl").apply { start() }
    private val handler = android.os.Handler(thread.looper)
    private val pending = java.util.concurrent.atomic.AtomicBoolean(false)

    private var eglDisplay = android.opengl.EGL14.EGL_NO_DISPLAY
    private var eglContext = android.opengl.EGL14.EGL_NO_CONTEXT
    private var eglSurface = android.opengl.EGL14.EGL_NO_SURFACE
    private var eglWindow: android.view.Surface? = null
    private var surfaceTexture: android.graphics.SurfaceTexture? = null
    private var ready = false

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    fun updateConfig(meshId: String?, material: String, colorArgb: Int, yaw: Float, pitch: Float) {
        renderer.meshId = meshId
        renderer.materialMode = material
        renderer.colorArgb = colorArgb
        renderer.yaw = yaw
        renderer.pitch = pitch
        requestRender()
    }

    fun setPose(body: BodyPose) {
        renderer.lift = body.lift
        renderer.rollDeg = body.roll
        renderer.sx = body.sx
        renderer.sy = body.sy
        requestRender()
    }

    private fun requestRender() {
        if (pending.compareAndSet(false, true)) {
            handler.post {
                pending.set(false)
                if (ready) {
                    try {
                        renderer.onDrawFrame()
                        android.opengl.EGL14.eglSwapBuffers(eglDisplay, eglSurface)
                    } catch (e: Exception) {
                        android.util.Log.w("PlushGl", "render failed", e)
                    }
                }
            }
        }
    }

    override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, width: Int, height: Int) {
        surfaceTexture = st
        handler.post {
            try {
                setupEgl(st)
                renderer.onSurfaceCreated()
                renderer.onSurfaceChanged(width, height)
                ready = true
            } catch (e: Exception) {
                android.util.Log.w("PlushGl", "egl setup failed", e)
            }
        }
        requestRender()
    }

    private fun setupEgl(st: android.graphics.SurfaceTexture) {
        eglDisplay = android.opengl.EGL14.eglGetDisplay(android.opengl.EGL14.EGL_DEFAULT_DISPLAY)
        val ver = IntArray(2)
        android.opengl.EGL14.eglInitialize(eglDisplay, ver, 0, ver, 1)
        val configAttrs = intArrayOf(
            android.opengl.EGL14.EGL_RED_SIZE, 8,
            android.opengl.EGL14.EGL_GREEN_SIZE, 8,
            android.opengl.EGL14.EGL_BLUE_SIZE, 8,
            android.opengl.EGL14.EGL_ALPHA_SIZE, 8,
            android.opengl.EGL14.EGL_DEPTH_SIZE, 24,
            android.opengl.EGL14.EGL_RENDERABLE_TYPE, 0x40, // EGL_OPENGL_ES3_BIT_KHR
            android.opengl.EGL14.EGL_SURFACE_TYPE, android.opengl.EGL14.EGL_WINDOW_BIT,
            android.opengl.EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val num = IntArray(1)
        android.opengl.EGL14.eglChooseConfig(eglDisplay, configAttrs, 0, configs, 0, 1, num, 0)
        val config = configs[0] ?: throw IllegalStateException("no EGL config")
        val ctxAttrs = intArrayOf(
            android.opengl.EGL14.EGL_CONTEXT_CLIENT_VERSION, 3,
            android.opengl.EGL14.EGL_NONE,
        )
        eglContext = android.opengl.EGL14.eglCreateContext(eglDisplay, config, android.opengl.EGL14.EGL_NO_CONTEXT, ctxAttrs, 0)
        val win = android.view.Surface(st)
        eglWindow = win
        eglSurface = android.opengl.EGL14.eglCreateWindowSurface(eglDisplay, config, win, intArrayOf(android.opengl.EGL14.EGL_NONE), 0)
        android.opengl.EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
    }

    override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, width: Int, height: Int) {
        handler.post {
            if (ready) renderer.onSurfaceChanged(width, height)
        }
        requestRender()
    }

    override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean {
        ready = false
        handler.post {
            try {
                android.opengl.EGL14.eglMakeCurrent(eglDisplay, android.opengl.EGL14.EGL_NO_SURFACE, android.opengl.EGL14.EGL_NO_SURFACE, android.opengl.EGL14.EGL_NO_CONTEXT)
                if (eglSurface != android.opengl.EGL14.EGL_NO_SURFACE) android.opengl.EGL14.eglDestroySurface(eglDisplay, eglSurface)
                if (eglContext != android.opengl.EGL14.EGL_NO_CONTEXT) android.opengl.EGL14.eglDestroyContext(eglDisplay, eglContext)
                if (eglDisplay != android.opengl.EGL14.EGL_NO_DISPLAY) android.opengl.EGL14.eglTerminate(eglDisplay)
            } catch (_: Exception) {}
            eglSurface = android.opengl.EGL14.EGL_NO_SURFACE
            eglContext = android.opengl.EGL14.EGL_NO_CONTEXT
            eglDisplay = android.opengl.EGL14.EGL_NO_DISPLAY
            eglWindow?.release()
            eglWindow = null
            st.release()
        }
        return false
    }

    override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.post { thread.quitSafely() }
    }
}

internal class PlushGlHolder {
    var view: PlushGlView? = null
    var body: BodyPose? = null
}

private class PlushRenderer(private val context: Context) {
    @Volatile var meshId: String? = null
    @Volatile var materialMode: String = "plush"
    @Volatile var colorArgb: Int = 0xFFFF8A1F.toInt()
    @Volatile var yaw: Float = 0f
    @Volatile var pitch: Float = 0f
    @Volatile var lift: Float = 0f
    @Volatile var rollDeg: Float = 0f
    @Volatile var sx: Float = 1f
    @Volatile var sy: Float = 1f

    private var surfaceW = 0
    private var surfaceH = 0

    private var plushProgram = 0
    private var clayProgram = 0
    private var plushU: Map<String, Int> = emptyMap()
    private var clayU: Map<String, Int> = emptyMap()

    private var pileTex = 0
    private var brushedTex = 0
    private var dyeTex = 0
    private var lastColorKey = -1

    private var loadedMeshId: String? = null
    private var surfaceVao = 0
    private var strandVao = 0
    private var surfaceBuffers = IntArray(2)
    private var rootBuffer = 0
    private var vertexCount = 0
    private var indexCount = 0
    private var rootCount = 0
    private var cx = 50f
    private var cy = 50f
    private var radius = 50f
    private var extent = floatArrayOf(30f, 30f, 4f)

    fun onSurfaceCreated() {
        plushProgram = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        clayProgram = createProgram(VERTEX_SHADER, CLAY_FRAGMENT_SHADER)
        plushU = uniformMap(plushProgram)
        clayU = uniformMap(clayProgram)
        GLES30.glUseProgram(plushProgram)
        GLES30.glUniform1i(plushU["pile"] ?: -1, 0)
        GLES30.glUniform1i(plushU["brushedPile"] ?: -1, 2)
        GLES30.glUniform1i(plushU["dyeRamp"] ?: -1, 3)

        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glFrontFace(GLES30.GL_CW)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)

        createTextures()
        loadedMeshId = null
        lastColorKey = -1
    }

    private fun uniformMap(program: Int): Map<String, Int> =
        listOf("view", "pivot", "extent", "radius", "shell", "strandWidth", "pass",
            "poseOffset", "poseRoll", "poseSx", "poseSy", "color", "pile", "brushedPile", "dyeRamp")
            .associateWith { GLES30.glGetUniformLocation(program, it) }

    fun onSurfaceChanged(width: Int, height: Int) {
        surfaceW = width
        surfaceH = height
    }

    private fun createTextures() {
        val ids = IntArray(3)
        GLES30.glGenTextures(3, ids, 0)
        pileTex = ids[0]
        brushedTex = ids[1]
        dyeTex = ids[2]

        // 0: 纤维贴图（Image-bot fiberTile 同算法）
        val tile = createFiberTile()
        val px = IntArray(TILE * TILE)
        tile.getPixels(px, 0, TILE, 0, 0, TILE, TILE)
        val rgba = ByteArray(TILE * TILE * 4)
        for (i in px.indices) {
            val c = px[i]
            rgba[i * 4] = ((c shr 16) and 0xFF).toByte()
            rgba[i * 4 + 1] = ((c shr 8) and 0xFF).toByte()
            rgba[i * 4 + 2] = (c and 0xFF).toByte()
            rgba[i * 4 + 3] = ((c ushr 24) and 0xFF).toByte()
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, pileTex)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, TILE, TILE, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(rgba))
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_REPEAT)

        // 2: 3D 根密度噪声（Image-bot rootVolume 同数据）
        val roots = context.assets.open("avatar_fluffy/root_volume.bin").use { it.readBytes() }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, brushedTex)
        GLES30.glTexImage3D(
            GLES30.GL_TEXTURE_3D, 0, GLES30.GL_R8, ROOT_SIDE, ROOT_SIDE, ROOT_SIDE, 0,
            GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(roots),
        )
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_3D)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_REPEAT)

        // 3: 染料渐变（每帧颜色变化时更新）
        GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, dyeTex)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, DYE_RAMP_SIZE, 1, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
    }

    fun onDrawFrame() {
        if (surfaceW <= 0 || surfaceH <= 0) return
        val box = min(surfaceW, surfaceH)
        val offX = (surfaceW - box) / 2
        val offY = (surfaceH - box) / 2

        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glViewport(0, 0, surfaceW, surfaceH)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        if (box <= 0) return

        val id = meshId
        if (id != loadedMeshId) {
            loadedMeshId = id
            releaseMesh()
            if (id != null) loadMesh(id)
        }
        if (surfaceVao == 0) return

        val argb = colorArgb
        if (argb != lastColorKey) {
            lastColorKey = argb
            updateDyeRamp(argb)
        }

        GLES30.glViewport(offX, offY, box, box)
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
        GLES30.glScissor(offX, offY, box, box)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        val scale = box / 100f
        val detail = min(1f, scale / FULL_DETAIL)
        val shells = max(2, ceil(SHELLS * detail).toInt())
        val drawnShells = if (scale <= FULL_DETAIL) shells - 1 else shells
        val strandPasses = max(2, ceil(ROOT_PASSES * sqrt(detail.toDouble())).toInt())

        val y = yaw.toDouble()
        val p = pitch.toDouble()
        val cY = cos(y).toFloat(); val sY = sin(y).toFloat()
        val cP = cos(p).toFloat(); val sP = sin(p).toFloat()
        val facing = cY * cP
        val view = floatArrayOf(
            cY, sY * sP, -sY * cP,
            0f, cP, sP,
            sY, -cY * sP, facing,
        )

        val isClay = materialMode == "clay"
        val program = if (isClay) clayProgram else plushProgram
        val u = if (isClay) clayU else plushU
        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix3fv(u["view"] ?: -1, 1, false, view, 0)
        GLES30.glUniform3f(u["pivot"] ?: -1, cx, cy, 0f)
        GLES30.glUniform3f(u["extent"] ?: -1, extent[0], extent[1], extent[2])
        GLES30.glUniform1f(u["radius"] ?: -1, radius)
        GLES30.glUniform2f(u["poseOffset"] ?: -1, 0f, lift)
        GLES30.glUniform1f(u["poseRoll"] ?: -1, Math.toRadians(rollDeg.toDouble()).toFloat())
        GLES30.glUniform1f(u["poseSx"] ?: -1, sx)
        GLES30.glUniform1f(u["poseSy"] ?: -1, sy)
        GLES30.glUniform3f(u["color"] ?: -1, ((argb shr 16) and 0xFF) / 255f, ((argb shr 8) and 0xFF) / 255f, (argb and 0xFF) / 255f)

        if (isClay) {
            GLES30.glEnable(GLES30.GL_CULL_FACE)
            GLES30.glBindVertexArray(surfaceVao)
            GLES30.glUniform1i(u["pass"] ?: -1, PASS_BODY)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_INT, 0)
            GLES30.glBindVertexArray(0)
            GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
            return
        }

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, pileTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, brushedTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, dyeTex)

        // 实体底层
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glBindVertexArray(surfaceVao)
        GLES30.glUniform1i(u["pass"] ?: -1, PASS_BODY)
        GLES30.glUniform1f(u["shell"] ?: -1, 0f)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_INT, 0)

        // 毛壳：由内向外逐层抬起
        GLES30.glUniform1i(u["pass"] ?: -1, PASS_SHELL)
        for (layer in 1..drawnShells) {
            GLES30.glUniform1f(u["shell"] ?: -1, layer.toFloat() / shells)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_INT, 0)
        }

        // 毛丝：每根 8 顶点实例，按 passes 均匀取一部分
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glBindVertexArray(strandVao)
        GLES30.glUniform1i(u["pass"] ?: -1, PASS_STRAND)
        GLES30.glUniform1f(u["strandWidth"] ?: -1, ROOT_PASSES.toFloat() / strandPasses)
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 8, rootsIn(rootCount, strandPasses))
        GLES30.glBindVertexArray(0)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
    }

    private fun updateDyeRamp(argb: Int) {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        val bytes = dyeRamp(r, g, b)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, dyeTex)
        GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, DYE_RAMP_SIZE, 1, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(bytes))
    }

    private fun loadMesh(id: String) {
        val raw = try {
            context.assets.open("avatar_fluffy/$id.bin").use { it.readBytes() }
        } catch (e: Exception) {
            return
        }
        val buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val magic = ByteArray(4)
        buf.get(magic)
        if (String(magic) != "FLFY") return
        cx = buf.float
        cy = buf.float
        radius = buf.float
        extent = floatArrayOf(buf.float, buf.float, buf.float)
        buf.float // minX
        buf.float // minY
        buf.float // maxX
        buf.float // maxY
        vertexCount = buf.int
        indexCount = buf.int
        buf.int // coarse.start
        buf.int // coarse.count
        buf.int // fine.start
        buf.int // fine.count
        rootCount = buf.int
        val vertexOff = buf.position()
        val indexOff = vertexOff + vertexCount * 24
        val rootOff = indexOff + indexCount * 4
        if (raw.size < rootOff + rootCount * 32) return

        val ids = IntArray(2)
        GLES30.glGenVertexArrays(2, ids, 0)
        surfaceVao = ids[0]
        strandVao = ids[1]
        GLES30.glGenBuffers(2, surfaceBuffers, 0)
        val rootIds = IntArray(1)
        GLES30.glGenBuffers(1, rootIds, 0)
        rootBuffer = rootIds[0]

        // surface: position + normal
        GLES30.glBindVertexArray(surfaceVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, surfaceBuffers[0])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vertexCount * 24, slice(raw, vertexOff, vertexCount * 24), GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 24, 12)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, surfaceBuffers[1])
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, indexCount * 4, slice(raw, indexOff, indexCount * 4), GLES30.GL_STATIC_DRAW)

        // strands: position, normal, seed; instanced per root
        GLES30.glBindVertexArray(strandVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, rootBuffer)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, rootCount * 32, slice(raw, rootOff, rootCount * 32), GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 32, 0)
        GLES30.glVertexAttribDivisor(0, 1)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 32, 12)
        GLES30.glVertexAttribDivisor(1, 1)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, 32, 24)
        GLES30.glVertexAttribDivisor(2, 1)
        GLES30.glBindVertexArray(0)
    }

    private fun slice(raw: ByteArray, offset: Int, length: Int): ByteBuffer =
        ByteBuffer.wrap(raw, offset, length).slice().order(ByteOrder.LITTLE_ENDIAN)

    private fun releaseMesh() {
        if (surfaceVao != 0) {
            GLES30.glDeleteVertexArrays(1, intArrayOf(surfaceVao), 0)
            GLES30.glDeleteVertexArrays(1, intArrayOf(strandVao), 0)
            GLES30.glDeleteBuffers(2, surfaceBuffers, 0)
            GLES30.glDeleteBuffers(1, intArrayOf(rootBuffer), 0)
            surfaceVao = 0; strandVao = 0; rootBuffer = 0
        }
    }

    private fun createProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compile(GLES30.GL_VERTEX_SHADER, vertexSrc)
        val fs = compile(GLES30.GL_FRAGMENT_SHADER, fragmentSrc)
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, vs)
        GLES30.glAttachShader(p, fs)
        GLES30.glLinkProgram(p)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(p)
            GLES30.glDeleteProgram(p)
            throw RuntimeException("fluffy program link failed: $log")
        }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        return p
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(s)
            GLES30.glDeleteShader(s)
            throw RuntimeException("fluffy shader compile failed: $log")
        }
        return s
    }

    private fun createFiberTile(): Bitmap {
        val bmp = Bitmap.createBitmap(TILE, TILE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(0xFF252525.toInt())
        var seed = 9213
        fun rnd(): Float {
            seed = (seed * 1664525 + 1013904223)
            return (seed.toLong() and 0xFFFFFFFFL).toFloat() / 4294967296f
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        val path = Path()
        repeat(1400) {
            val x = rnd() * TILE
            val y = rnd() * TILE
            val angle = 2.4 * sin((y * Math.PI) / 32.0) + 1.4 * cos((x * Math.PI) / 32.0) + (rnd() - 0.5) * 3.3
            val dx = cos(angle).toFloat()
            val dy = sin(angle).toFloat()
            val length = 3 + rnd() * 8
            val curl = (rnd() - 0.5f) * length
            val grey = Math.round(55 + 200 * rnd())
            paint.color = (0xFF shl 24) or (grey shl 16) or (grey shl 8) or grey
            paint.strokeWidth = 0.8f + rnd() * 1.5f
            for (ox in intArrayOf(-TILE, 0, TILE)) for (oy in intArrayOf(-TILE, 0, TILE)) {
                if (x + ox < -12 || x + ox > TILE + 12 || y + oy < -12 || y + oy > TILE + 12) continue
                path.reset()
                path.moveTo(x + ox, y + oy)
                path.quadTo(
                    x + ox + dx * length * 0.5f - dy * curl,
                    y + oy + dy * length * 0.5f + dx * curl,
                    x + ox + dx * length,
                    y + oy + dy * length,
                )
                canvas.drawPath(path, paint)
            }
        }
        return bmp
    }

    companion object {
        private const val TILE = 128
        private const val ROOT_SIDE = 64
        private const val SHELLS = 5
        private const val FULL_DETAIL = 2.56f
        private const val ROOT_PASSES = 8
        private const val PASS_BODY = 0
        private const val PASS_SHELL = 1
        private const val PASS_STRAND = 2
        private const val DYE_RAMP_SIZE = 96
        private const val DYE_RAMP_RANGE = 2.4

        private fun rootsIn(total: Int, passes: Int): Int {
            var count = 0
            for (pass in 0 until passes) count += ceil((total - pass).toDouble() / ROOT_PASSES).toInt()
            return count
        }

        private fun smoothstep(low: Double, high: Double, value: Double): Double {
            val t = max(0.0, min(1.0, (value - low) / (high - low)))
            return t * t * (3 - 2 * t)
        }

        private fun shoulder(distance: Double, room: Double): Double {
            val knee = room / 2
            return if (distance <= knee) distance else room - knee * Math.exp((knee - distance) / knee)
        }

        private fun toLinear(v: Double): Double {
            val s = v / 255.0
            return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }

        private fun fromLinear(v: Double): Double = 255.0 * (if (v <= 0.0031308) 12.92 * v else 1.055 * v.pow(1 / 2.4) - 0.055)

        private fun toOklch(c: DoubleArray): DoubleArray {
            val r = toLinear(c[0]); val g = toLinear(c[1]); val b = toLinear(c[2])
            val l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
            val m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
            val s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
            val L = 0.2104542553 * l + 0.793617785 * m - 0.0040720468 * s
            val A = 1.9779984951 * l - 2.428592205 * m + 0.4505937099 * s
            val B = 0.0259040371 * l + 0.7827717662 * m - 0.8086757666 * s
            var h = Math.atan2(B, A) * 180.0 / Math.PI
            if (h < 0) h += 360.0
            return doubleArrayOf(L, hypot(A, B), h)
        }

        private fun oklchLinear(L: Double, C: Double, h: Double): DoubleArray {
            val a = C * cos(h * Math.PI / 180.0)
            val b = C * sin(h * Math.PI / 180.0)
            val l = (L + 0.3963377774 * a + 0.2158037573 * b).pow(3)
            val m = (L - 0.1055613458 * a - 0.0638541728 * b).pow(3)
            val s = (L - 0.0894841775 * a - 1.291485548 * b).pow(3)
            return doubleArrayOf(
                4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
                -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
                -0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s,
            )
        }

        private fun oklch(L: Double, C: Double, h: Double): DoubleArray {
            fun fits(c: Double) = oklchLinear(L, c, h).all { it >= -1e-4 && it <= 1.0001 }
            var lo = 0.0
            var hi = C
            if (!fits(hi)) {
                repeat(20) {
                    val mid = (lo + hi) / 2
                    if (fits(mid)) lo = mid else hi = mid
                }
                hi = lo
            }
            return oklchLinear(L, hi, h).map { fromLinear(it) }.toDoubleArray()
        }

        /** 移植 Image-bot dye.ts：按曝光量查色的 96 阶染料渐变。 */
        private fun dyeRamp(r: Int, g: Int, b: Int): ByteArray {
            val rgb = doubleArrayOf(r.toDouble(), g.toDouble(), b.toDouble())
            val (lightness, chroma, hue) = toOklch(rgb).let { Triple(it[0], it[1], it[2]) }
            val yellow = (1 - smoothstep(22.0, 32.0, abs(hue - 90.0))) *
                smoothstep(0.025, 0.085, chroma) * smoothstep(0.54, 0.75, lightness)
            val value = max(rgb[0], max(rgb[1], rgb[2]))
            val dye = rgb.map { if (value != 0.0) it / value else 1.0 }
            val weakest = dye.min()
            val peak = doubleArrayOf(
                255 * (dye[0] + (1 - dye[0]) * (0.16 + 0.84 * (dye[0] - weakest))),
                255 * (dye[1] + (1 - dye[1]) * (0.16 + 0.84 * (dye[1] - weakest))),
                255 * (dye[2] + (1 - dye[2]) * (0.16 + 0.84 * (dye[2] - weakest))),
            )
            val peakLightness = toOklch(peak)[0]
            val mid = max(0.16, min(lightness, peakLightness - 0.025))
            val midChroma = chroma * min(1.0, mid / max(0.001, lightness))
            val headroom = peakLightness - mid
            val row = ByteArray(DYE_RAMP_SIZE * 4)
            for (i in 0 until DYE_RAMP_SIZE) {
                val exposure = ((i + 0.5) * DYE_RAMP_RANGE) / DYE_RAMP_SIZE
                val delta = 0.82 * (Math.cbrt(exposure) - 1)
                val L = if (delta < 0) mid - shoulder(-delta, mid) else mid + shoulder(delta, headroom)
                val out = oklch(L, midChroma * min(1.0, L / mid), hue)
                row[i * 4] = Math.round(out[0]).coerceIn(0, 255).toByte()
                row[i * 4 + 1] = Math.round(out[1]).coerceIn(0, 255).toByte()
                row[i * 4 + 2] = Math.round(out[2]).coerceIn(0, 255).toByte()
                row[i * 4 + 3] = Math.round(255 * yellow).coerceIn(0, 255).toByte()
            }
            return row
        }

        private val CLAY_FRAGMENT_SHADER = """
            #version 300 es
            precision highp float;
            precision highp int;
            uniform vec3 color;
            in vec3 N;
            out vec4 result;
            void main() {
              vec3 n = normalize(N);
              vec3 light = normalize(vec3(-.52, -.83, .62));
              float diff = dot(n, light);
              float wrap = clamp((diff + .65) / 1.65, 0., 1.);
              // 黏土：柔和体积明暗 + 左上高光，保持 Image-bot clay 的橡皮泥感。
              float shade = .66 + .44 * wrap;
              vec3 halfV = normalize(light + vec3(0., 0., 1.));
              float spec = pow(clamp(dot(n, halfV), 0., 1.), 16.0) * .22;
              float rim = pow(1. - clamp(abs(n.z), 0., 1.), 2.0) * .10;
              vec3 base = color * shade + mix(color, vec3(1.0), .55) * (spec + rim * wrap);
              result = vec4(base, 1.);
            }
        """.trimIndent()

        private val VERTEX_SHADER = """
            #version 300 es
            precision highp float;
            precision highp int;
            layout(location = 0) in vec3 position;
            layout(location = 1) in vec3 normal;
            layout(location = 2) in vec2 seed;
            uniform mat3 view;
            uniform vec3 pivot, extent;
            uniform float radius, shell, strandWidth;
            uniform int pass;
            uniform vec2 poseOffset;
            uniform float poseRoll, poseSx, poseSy;
            out vec3 N, pilePosition, lean;
            out float tip, variation, across;
            const int BODY = 0, SHELL = 1, STRAND = 2;
            void main() {
              vec3 n = normalize(normal), p = position;
              vec3 rounded = (position - pivot) / extent;
              vec3 shadingNormal = normalize(n + .78 * rounded);
              pilePosition = position;
              float wave = .21 * sin(dot(position, vec3(.11, .045, .08))) + .14 * sin(.13 * position.y - .07 * position.z);
              float angle = .22 + .94 * (view * shadingNormal).x + wave;
              vec3 sweep = transpose(view) * vec3(sin(angle), cos(angle), .18);
              lean = sweep - n * dot(n, sweep);
              tip = 0.; variation = .5; across = 0.;
              if (pass == SHELL) {
                p += n * shell * 1.10;
                p += lean * (1.05 * shell);
              }
              if (pass == STRAND) {
                tip = float(gl_VertexID / 2) / 3.;
                across = float(gl_VertexID % 2) * 2. - 1.;
                vec3 tangent = normalize(cross(n, abs(n.y) < .93 ? vec3(0, 1, 0) : vec3(1, 0, 0)));
                vec3 bitangent = cross(n, tangent);
                float flow = 2.3 * sin(.24 * p.x + .13 * p.z + sin(.22 * p.y)) + 1.3 * sin(.32 * p.y - .15 * p.x);
                float a2 = flow + (seed.x - .5) * 2.6;
                vec3 comb = lean + .24 * (tangent * cos(a2) + bitangent * sin(a2));
                vec3 bend = cross(n, comb);
                float len = mix(1.6, 3.8, seed.y);
                vec3 direction = n * (.30 + .18 * tip) + comb * (.93 - .12 * tip) + bend * (seed.x - .5) * .45 * tip;
                pilePosition += comb * (.7 * len * tip);
                p += n * .52;
                float width = (.073 + .11 * seed.y) * strandWidth;
                p += .065 * n + len * tip * direction;
                vec3 screenDir = view * (direction + .06 * comb);
                vec2 widthDir = normalize(vec2(-screenDir.y, screenDir.x) + vec2(.0001, 0));
                p += transpose(view) * vec3(widthDir * across * width * (1. - .94 * tip), 0);
                shadingNormal = normalize(shadingNormal + .19 * comb);
                variation = seed.x;
              }
              vec3 projected = view * (p - pivot);
              N = view * shadingNormal;
              vec2 vb = pivot.xy + projected.xy;
              vb = vec2(50.) + (vb - vec2(50.)) * vec2(poseSx, poseSy);
              float cr = cos(poseRoll), sr = sin(poseRoll);
              vb = vec2(50.) + vec2(cr * (vb.x - 50.) - sr * (vb.y - 50.), sr * (vb.x - 50.) + cr * (vb.y - 50.));
              vb += poseOffset;
              gl_Position = vec4(vb.x / 50. - 1., 1. - vb.y / 50., -projected.z / radius, 1.);
            }
        """.trimIndent()

        private val FRAGMENT_SHADER = """
            #version 300 es
            precision highp float;
            precision highp int;
            uniform sampler2D pile;
            uniform sampler2D dyeRamp;
            uniform highp sampler3D brushedPile;
            uniform vec3 color;
            uniform int pass;
            uniform float shell;
            in vec3 N, pilePosition, lean;
            in float tip, variation, across;
            out vec4 result;
            const int BODY = 0, SHELL = 1, STRAND = 2;
            float brushedHeight() {
              vec3 uvw = pilePosition / 15.;
              vec3 stepUV = lean * .019;
              float locks = 4. * texture(brushedPile, uvw).r;
              for (int i = 1; i <= 3; i++) {
                vec3 delta = float(i) * stepUV;
                locks += (4. - float(i)) * (texture(brushedPile, uvw + delta).r + texture(brushedPile, uvw - delta).r);
              }
              float tuft = texture(brushedPile, uvw * .42).r;
              return clamp(.5 + 1.65 * (locks / 16. - .5) + .16 * (tuft - .5), 0., 1.);
            }
            void main() {
              vec3 n = normalize(N);
              vec3 light = normalize(vec3(-.52, -.83, .62));
              float diffuse = dot(n, light);
              float wrap = clamp((diffuse + .65) / 1.65, 0., 1.);
              float facingLight = clamp(.66 + .34 * diffuse, 0., 1.);
              float diffuseLevel = .87 + .13 * wrap;
              float sheen = .014 * wrap * wrap;
              float rimExposure = 1.;
              float height = brushedHeight();
              float pileFill = .925 + .075 * smoothstep(.22, .81, height);
              if (pass == STRAND) {
                float edge = min(1., abs(across));
                float glint = smoothstep(.08, .82, tip) * (1. - .32 * edge * edge);
                diffuseLevel *= .935 + .11 * variation + .035 * clamp(tip, 0., 1.);
                sheen += (.012 + .20 * glint) * (.44 + .56 * variation) * facingLight;
              } else {
                float layer = pass == SHELL ? shell : 0.;
                if (pass == SHELL && height < .21 + .59 * layer) discard;
                diffuseLevel *= .895 + .16 * height + .035 * layer;
                sheen += (.012 + .13 * smoothstep(.41, .86, height) + .022 * layer) * facingLight;
                rimExposure = .80 + .34 * layer;
              }
              float grazing = 1. - smoothstep(.09, .83, abs(n.z));
              float backlit = smoothstep(-.20, .79, dot(n.xy, vec2(.66, -.75)));
              float fiberLight = sheen + .46 * grazing * backlit * rimExposure;
              float backing = diffuseLevel * pileFill;
              float exposure = backing * backing * (.72 + .39 * wrap) + 1.45 * fiberLight * pileFill;
              vec4 ramp = texture(dyeRamp, vec2(exposure / 2.4, .5));
              vec3 base = ramp.rgb;
              if (ramp.a > 0.) {
                float value = max(color.r, max(color.g, color.b));
                vec3 dye = color / max(value, .001);
                float weakest = min(dye.r, min(dye.g, dye.b));
                vec3 scatter = (1. - dye) * (.09 + .91 * (dye - weakest)) * clamp(1.85 * fiberLight, 0., 1.);
                float brightness = clamp(value * diffuseLevel + (.35 + .65 * value) * fiberLight, 0., 1.);
                base = mix(base, (dye + scatter) * brightness * pileFill, ramp.a);
              }
              result = vec4(base, 1.);
            }
        """.trimIndent()
    }
}

/** 侧边栏/群聊等小尺寸静态头像：用同一套 GLES 渲染器离屏渲染成位图并缓存，避免退化成 2D 毛刺精灵。 */
internal object FluffyOffscreen {
    private const val MAX_SIZE = 512
    private val cache = android.util.LruCache<String, Bitmap>(48)
    private val thread = android.os.HandlerThread("fluffy-offscreen").apply { start() }
    private val handler = android.os.Handler(thread.looper)
    private var eglDisplay = android.opengl.EGL14.EGL_NO_DISPLAY
    private var eglContext = android.opengl.EGL14.EGL_NO_CONTEXT
    private var eglSurface = android.opengl.EGL14.EGL_NO_SURFACE
    private var renderer: PlushRenderer? = null
    private var appContext: Context? = null

    fun key(
        meshId: String,
        material: String,
        colorArgb: Int,
        yaw: Float,
        pitch: Float,
        sizePx: Int,
    ): String = "$meshId|$material|$colorArgb|${"%.3f".format(yaw)}|${"%.3f".format(pitch)}|$sizePx"

    fun cached(key: String): Bitmap? = cache.get(key)

    /** 同步等待离屏渲染完成（调用方在 IO 线程）。 */
    fun render(
        context: Context,
        key: String,
        meshId: String,
        material: String,
        colorArgb: Int,
        yaw: Float,
        pitch: Float,
        sizePx: Int,
    ): Bitmap? {
        cache.get(key)?.let { return it }
        val target = sizePx.coerceIn(16, MAX_SIZE)
        val renderSize = if (target <= 256) (target * 2).coerceAtMost(MAX_SIZE) else target
        val latch = java.util.concurrent.CountDownLatch(1)
        var result: Bitmap? = null
        handler.post {
            try {
                appContext = context.applicationContext
                ensureEgl()
                val r = renderer ?: return@post
                r.meshId = meshId
                r.materialMode = material
                r.colorArgb = colorArgb
                r.yaw = yaw
                r.pitch = pitch
                r.lift = 0f
                r.rollDeg = 0f
                r.sx = 1f
                r.sy = 1f
                r.onSurfaceChanged(renderSize, renderSize)
                r.onDrawFrame()
                val buf = ByteBuffer.allocateDirect(renderSize * renderSize * 4).order(ByteOrder.nativeOrder())
                GLES30.glFinish()
                GLES30.glReadPixels(0, 0, renderSize, renderSize, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
                buf.rewind()
                val raw = Bitmap.createBitmap(renderSize, renderSize, Bitmap.Config.ARGB_8888)
                raw.copyPixelsFromBuffer(buf)
                val flip = android.graphics.Matrix().apply { postScale(1f, -1f, renderSize / 2f, renderSize / 2f) }
                val upright = Bitmap.createBitmap(raw, 0, 0, renderSize, renderSize, flip, true)
                raw.recycle()
                val finalBmp = if (renderSize != target) {
                    Bitmap.createScaledBitmap(upright, target, target, true).also { upright.recycle() }
                } else upright
                result = finalBmp
                cache.put(key, finalBmp)
            } catch (e: Exception) {
                android.util.Log.w("FluffyOffscreen", "render failed", e)
            } finally {
                latch.countDown()
            }
        }
        latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
        return result ?: cache.get(key)
    }

    private fun ensureEgl() {
        if (renderer != null && eglDisplay != android.opengl.EGL14.EGL_NO_DISPLAY) return
        val d = android.opengl.EGL14.eglGetDisplay(android.opengl.EGL14.EGL_DEFAULT_DISPLAY)
        val ver = IntArray(2)
        android.opengl.EGL14.eglInitialize(d, ver, 0, ver, 1)
        val attrs = intArrayOf(
            android.opengl.EGL14.EGL_RED_SIZE, 8,
            android.opengl.EGL14.EGL_GREEN_SIZE, 8,
            android.opengl.EGL14.EGL_BLUE_SIZE, 8,
            android.opengl.EGL14.EGL_ALPHA_SIZE, 8,
            android.opengl.EGL14.EGL_DEPTH_SIZE, 24,
            android.opengl.EGL14.EGL_RENDERABLE_TYPE, 0x40,
            android.opengl.EGL14.EGL_SURFACE_TYPE, android.opengl.EGL14.EGL_PBUFFER_BIT,
            android.opengl.EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val num = IntArray(1)
        android.opengl.EGL14.eglChooseConfig(d, attrs, 0, configs, 0, 1, num, 0)
        val config = configs[0] ?: throw IllegalStateException("no EGL config")
        val ctxAttrs = intArrayOf(android.opengl.EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, android.opengl.EGL14.EGL_NONE)
        val ctx = android.opengl.EGL14.eglCreateContext(d, config, android.opengl.EGL14.EGL_NO_CONTEXT, ctxAttrs, 0)
        val surfAttrs = intArrayOf(
            android.opengl.EGL14.EGL_WIDTH, MAX_SIZE,
            android.opengl.EGL14.EGL_HEIGHT, MAX_SIZE,
            android.opengl.EGL14.EGL_NONE,
        )
        val surf = android.opengl.EGL14.eglCreatePbufferSurface(d, config, surfAttrs, 0)
        android.opengl.EGL14.eglMakeCurrent(d, surf, surf, ctx)
        eglDisplay = d; eglContext = ctx; eglSurface = surf
        val app = appContext ?: throw IllegalStateException("no context")
        val r = PlushRenderer(app)
        r.onSurfaceCreated()
        renderer = r
    }
}
