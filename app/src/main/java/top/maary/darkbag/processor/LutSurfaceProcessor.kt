package top.maary.darkbag.processor

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * EGL lifecycle, background GL thread, and dual-surface (Viewfinder + MediaCodec Encoder)
 * frame scheduler for live 3D LUT / Log / Focus Peaking preview.
 *
 * Delegates shader compilation, uniform updates, 3D LUT uploads, and quad drawing to
 * [LutGlShaderPipeline].
 */
class LutSurfaceProcessor {

    private val thread = HandlerThread("GLThread")
    private val handler: Handler
    private val shaderPipeline = LutGlShaderPipeline()

    private var eglDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface = EGL14.EGL_NO_SURFACE
    private var pbufferSurface = EGL14.EGL_NO_SURFACE
    private var eglConfig: EGLConfig? = null

    private var inputSurfaceTexture: SurfaceTexture? = null
    private var inputTextureId = 0
    private var outputSurface: Surface? = null
    private var width = 0
    private var height = 0

    private var encoderEglSurface = EGL14.EGL_NO_SURFACE
    private var encoderWidth = 0
    private var encoderHeight = 0
    @Volatile private var isEncoderActive = false

    internal data class ResolvedSurfaceLook(
        val lutSize: Int,
        val logType: Int,
        val gamutMatrix: FloatArray,
        val colorEngineMode: Int,
        val tonePostLut: Boolean
    )

    private var currentLutSize = 0
    private var currentLogType = 0
    private var currentTonePostLut = false
    private var currentGamutMatrix = floatArrayOf(
        1f, 0f, 0f,
        0f, 1f, 0f,
        0f, 0f, 1f
    )
    @Volatile private var previewLutEnabled = true

    private var inputWidth = 0
    private var inputHeight = 0

    private val transformMatrix = FloatArray(16)
    private var currentColorEngineMode = 2
    private var currentWbPreviewMatrix = LutGlShaderPipeline.IDENTITY_MATRIX_3X3.copyOf()

    @Volatile private var isFocusPeakingEnabled = false
    @Volatile private var previewGain = 1.0f
    @Volatile private var previewInputDomain = 0

    private val frameGainLock = Any()
    private val frameGains = object : LinkedHashMap<Long, Float>(65, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Float>?): Boolean =
            size > 64
    }

    @Volatile private var rawMotionEnabled = false
    @Volatile private var lastRawFrameNs = 0L

    private var rawBayerTextureId = 0
    private var currentRawTexWidth = 0
    private var currentRawTexHeight = 0

    private var rawLscTextureId = 0
    private var currentLscCols = 0
    private var currentLscRows = 0
    private var lscFloatBuffer: FloatBuffer? = null

    init {
        thread.start()
        handler = Handler(thread.looper)
        handler.post { initGl() }
    }

    fun setFocusPeakingEnabled(enabled: Boolean) {
        handler.post {
            isFocusPeakingEnabled = enabled
        }
    }

    /** Viewfinder-only gain used to compensate HDR+ ZSL underexposure. */
    fun setPreviewGain(gain: Float) {
        previewGain = gain.coerceIn(1.0f, 8.0f)
    }

    fun registerFrameGain(timestampNs: Long, gain: Float) {
        if (timestampNs == 0L) return
        synchronized(frameGainLock) {
            frameGains[timestampNs] = gain.coerceIn(1.0f, 8.0f)
        }
    }

    fun clearFrameGains() {
        synchronized(frameGainLock) {
            frameGains.clear()
        }
    }

    internal fun resolvePreviewGainForTimestamp(timestampNs: Long): Float {
        if (timestampNs != 0L) {
            synchronized(frameGainLock) {
                frameGains[timestampNs]?.let { return it }
            }
        }
        return previewGain
    }

    fun setPreviewInputDomain(domain: Int) {
        handler.post {
            previewInputDomain = domain
        }
    }

    fun setToneAdjustments(adjustments: top.maary.darkbag.models.BasicAdjustments?) {
        val params = if (adjustments == null) {
            LutGlShaderPipeline.PreviewToneParams()
        } else {
            LutGlShaderPipeline.PreviewToneParams(
                exposure = adjustments.exposure,
                contrast = adjustments.contrast,
                saturation = adjustments.saturation,
                highlights = adjustments.highlights,
                shadows = adjustments.shadows,
                whites = adjustments.whites,
                blacks = adjustments.blacks
            )
        }
        shaderPipeline.setToneAdjustments(params)
    }

    fun setRawMotionEnabled(enabled: Boolean) {
        rawMotionEnabled = enabled
        if (!enabled) {
            lastRawFrameNs = 0L
            handler.post {
                if (!rawMotionEnabled) {
                    lastRawFrameNs = 0L
                }
            }
        }
    }

    fun setPreviewLutEnabled(enabled: Boolean) {
        previewLutEnabled = enabled
        handler.post {
            previewLutEnabled = enabled
        }
    }

    internal fun resolveViewfinderLook(): ResolvedSurfaceLook =
        resolveSurfaceLook(
            previewEnabled = previewLutEnabled,
            isEncoder = false,
            lutSize = currentLutSize,
            logType = currentLogType,
            gamutMatrix = currentGamutMatrix,
            colorEngineMode = currentColorEngineMode,
            tonePostLut = currentTonePostLut
        )

    internal fun resolveEncoderLook(): ResolvedSurfaceLook =
        resolveSurfaceLook(
            previewEnabled = previewLutEnabled,
            isEncoder = true,
            lutSize = currentLutSize,
            logType = currentLogType,
            gamutMatrix = currentGamutMatrix,
            colorEngineMode = currentColorEngineMode,
            tonePostLut = currentTonePostLut
        )

    fun updateColorEngineMode(engineMode: Int) {
        handler.post {
            currentColorEngineMode = engineMode
        }
    }

    fun getInputSurface(w: Int, h: Int, onSurfaceReady: (Surface) -> Unit) {
        handler.post {
            if (!ensureContextCurrent()) return@post
            inputWidth = w
            inputHeight = h

            val textures = IntArray(1)
            GLES30.glGenTextures(1, textures, 0)
            val textureId = textures[0]

            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

            val surfaceTexture = SurfaceTexture(textureId)
            surfaceTexture.setDefaultBufferSize(w, h)
            surfaceTexture.setOnFrameAvailableListener({
                handler.post { drawFrame() }
            }, handler)

            val surface = Surface(surfaceTexture)

            this.inputTextureId = textureId
            this.inputSurfaceTexture = surfaceTexture

            onSurfaceReady(surface)
        }
    }

    fun releaseInputSurface() {
        handler.post {
            inputSurfaceTexture?.release()
            inputSurfaceTexture = null
            if (inputTextureId != 0 && ensureContextCurrent()) {
                GLES30.glDeleteTextures(1, intArrayOf(inputTextureId), 0)
            }
            inputTextureId = 0
        }
    }

    fun setOutputSurface(surface: Surface?, w: Int, h: Int) {
        handler.post {
            if (surface == null) {
                outputSurface = null
                releaseEglSurface()
            } else {
                setOutputSurfaceInternal(surface, w, h)
            }
        }
    }

    private fun setOutputSurfaceInternal(surface: Surface, w: Int, h: Int) {
        outputSurface = surface
        width = w
        height = h
        createEglSurface(surface)
    }

    fun setEncoderSurface(surface: Surface?, w: Int, h: Int) {
        handler.post {
            if (surface == null) {
                isEncoderActive = false
                releaseEncoderEglSurface()
            } else {
                encoderWidth = w
                encoderHeight = h
                createEncoderEglSurface(surface)
                isEncoderActive = true
            }
        }
    }

    private fun createEncoderEglSurface(surface: Surface) {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) return
        if (encoderEglSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglDestroySurface(eglDisplay, encoderEglSurface)
            encoderEglSurface = EGL14.EGL_NO_SURFACE
        }
        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        encoderEglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surface, surfaceAttribs, 0)
        if (encoderEglSurface == null || encoderEglSurface == EGL14.EGL_NO_SURFACE) {
            val error = EGL14.eglGetError()
            Log.e("LutProcessor", "createEncoderEglSurface failed: $error")
        }
    }

    private fun releaseEncoderEglSurface() {
        if (encoderEglSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglDestroySurface(eglDisplay, encoderEglSurface)
            encoderEglSurface = EGL14.EGL_NO_SURFACE
        }
    }

    fun updateLut(lutData: FloatArray?, size: Int, logType: Int, tonePostLut: Boolean = false) {
        handler.post {
            currentLogType = logType
            currentTonePostLut = tonePostLut
            currentGamutMatrix = LutGlShaderPipeline.getGamutMatrix(logType)
            if (lutData != null && size > 0 && ensureContextCurrent()) {
                currentLutSize = size
                shaderPipeline.uploadLutTexture(lutData, size)
            } else {
                currentLutSize = 0
            }
        }
    }

    fun setWbPreviewMatrix(matrix: FloatArray) {
        handler.post {
            currentWbPreviewMatrix = matrix.copyOf()
        }
    }

    fun release() {
        handler.post {
            releaseGl()
            thread.quitSafely()
        }
    }

    private fun initGl() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        EGL14.eglInitialize(eglDisplay, version, 0, version, 1)

        val attribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(eglDisplay, attribs, 0, configs, 0, 1, numConfigs, 0) ||
            numConfigs[0] <= 0 || configs[0] == null
        ) {
            Log.e("LutProcessor", "eglChooseConfig failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
            return
        }
        eglConfig = configs[0]

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (eglContext == null || eglContext == EGL14.EGL_NO_CONTEXT) {
            Log.e("LutProcessor", "eglCreateContext failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
            eglContext = EGL14.EGL_NO_CONTEXT
            return
        }

        val surfAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        pbufferSurface = EGL14.eglCreatePbufferSurface(eglDisplay, eglConfig, surfAttribs, 0)
        if (pbufferSurface == null || pbufferSurface == EGL14.EGL_NO_SURFACE) {
            Log.e("LutProcessor", "eglCreatePbufferSurface failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
            pbufferSurface = EGL14.EGL_NO_SURFACE
            return
        }
        if (!EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)) {
            Log.e("LutProcessor", "eglMakeCurrent(pbuffer) failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
            return
        }

        shaderPipeline.initProgramAndDummyLut()
    }

    private fun ensureContextCurrent(): Boolean {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglContext == EGL14.EGL_NO_CONTEXT) return false
        if (EGL14.eglGetCurrentContext() == eglContext) return true
        val target = when {
            eglSurface != EGL14.EGL_NO_SURFACE -> eglSurface
            pbufferSurface != EGL14.EGL_NO_SURFACE -> pbufferSurface
            else -> return false
        }
        return EGL14.eglMakeCurrent(eglDisplay, target, target, eglContext)
    }

    private fun createEglSurface(surface: Surface) {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) return
        if (eglSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(eglDisplay, eglSurface)
            eglSurface = EGL14.EGL_NO_SURFACE
        }

        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surface, surfaceAttribs, 0)
        if (eglSurface == null || eglSurface == EGL14.EGL_NO_SURFACE) {
            val error = EGL14.eglGetError()
            Log.e("LutProcessor", "eglCreateWindowSurface failed: $error")
            eglSurface = EGL14.EGL_NO_SURFACE
            if (pbufferSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)
            }
            return
        }
        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
    }

    private fun releaseEglSurface() {
        if (eglSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(eglDisplay, eglSurface)
            eglSurface = EGL14.EGL_NO_SURFACE
        }
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglContext != EGL14.EGL_NO_CONTEXT && pbufferSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)
        }
    }

    private fun uploadRawBayerTexture(buffer: ByteBuffer, w: Int, h: Int) {
        if (rawBayerTextureId == 0) {
            val textures = IntArray(1)
            GLES30.glGenTextures(1, textures, 0)
            rawBayerTextureId = textures[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, rawBayerTextureId)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        } else {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, rawBayerTextureId)
        }

        buffer.position(0)
        if (currentRawTexWidth != w || currentRawTexHeight != h) {
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R16UI,
                w, h, 0,
                GLES30.GL_RED_INTEGER, GLES30.GL_UNSIGNED_SHORT, buffer
            )
            currentRawTexWidth = w
            currentRawTexHeight = h
        } else {
            GLES30.glTexSubImage2D(
                GLES30.GL_TEXTURE_2D, 0, 0, 0,
                w, h,
                GLES30.GL_RED_INTEGER, GLES30.GL_UNSIGNED_SHORT, buffer
            )
        }
    }

    private fun uploadLscTexture(lscMap: FloatArray, rows: Int, cols: Int) {
        val planeSize = rows * cols
        if (lscMap.size < 4 * planeSize) return

        val numFloats = planeSize * 4
        var buf = lscFloatBuffer
        if (buf == null || buf.capacity() < numFloats) {
            buf = ByteBuffer.allocateDirect(numFloats * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
            lscFloatBuffer = buf
        }
        buf.clear()

        // lscMap is channel-major: idx(ch, row, col) = ch * rows * cols + row * cols + col
        // RGBA: R: ch 0, G: 0.5 * (ch 1 + ch 2), B: ch 3, A: 1.0f
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val gridIdx = r * cols + c
                val rGain = lscMap[0 * planeSize + gridIdx]
                val gGain = 0.5f * (lscMap[1 * planeSize + gridIdx] + lscMap[2 * planeSize + gridIdx])
                val bGain = lscMap[3 * planeSize + gridIdx]
                buf.put(rGain)
                buf.put(gGain)
                buf.put(bGain)
                buf.put(1.0f)
            }
        }
        buf.position(0)

        if (rawLscTextureId == 0) {
            val texs = IntArray(1)
            GLES30.glGenTextures(1, texs, 0)
            rawLscTextureId = texs[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, rawLscTextureId)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F,
                cols, rows, 0,
                GLES30.GL_RGBA, GLES30.GL_FLOAT, buf
            )
            currentLscCols = cols
            currentLscRows = rows
        } else {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, rawLscTextureId)
            if (currentLscCols != cols || currentLscRows != rows) {
                GLES30.glTexImage2D(
                    GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F,
                    cols, rows, 0,
                    GLES30.GL_RGBA, GLES30.GL_FLOAT, buf
                )
                currentLscCols = cols
                currentLscRows = rows
            } else {
                GLES30.glTexSubImage2D(
                    GLES30.GL_TEXTURE_2D, 0, 0, 0,
                    cols, rows,
                    GLES30.GL_RGBA, GLES30.GL_FLOAT, buf
                )
            }
        }
    }

    fun submitRawMotionFrame(frame: RawMotionFrame) {
        if (!rawMotionEnabled) return
        handler.post {
            if (!rawMotionEnabled) return@post
            if (isEncoderActive && encoderEglSurface != EGL14.EGL_NO_SURFACE && encoderWidth > 0 && encoderHeight > 0) {
                if (!EGL14.eglMakeCurrent(eglDisplay, encoderEglSurface, encoderEglSurface, eglContext)) {
                    val restore = when {
                        eglSurface != EGL14.EGL_NO_SURFACE -> eglSurface
                        pbufferSurface != EGL14.EGL_NO_SURFACE -> pbufferSurface
                        else -> EGL14.EGL_NO_SURFACE
                    }
                    if (restore != EGL14.EGL_NO_SURFACE) {
                        EGL14.eglMakeCurrent(eglDisplay, restore, restore, eglContext)
                    }
                    return@post
                }
                uploadRawBayerTexture(frame.bayerBuffer, frame.width, frame.height)
                val lscMap = frame.lensShadingMap
                val hasLsc = lscMap != null && frame.lensShadingRows > 1 && frame.lensShadingCols > 1
                if (hasLsc) {
                    uploadLscTexture(lscMap, frame.lensShadingRows, frame.lensShadingCols)
                }
                shaderPipeline.setPreviewGain(frame.digitalGain)
                val encoderLook = resolveEncoderLook()
                shaderPipeline.drawRawFrame(
                    targetWidth = encoderWidth,
                    targetHeight = encoderHeight,
                    frame = frame,
                    rawBayerTextureId = rawBayerTextureId,
                    rawLscTextureId = if (hasLsc) rawLscTextureId else 0,
                    currentLutSize = encoderLook.lutSize,
                    currentLogType = encoderLook.logType,
                    currentGamutMatrix = encoderLook.gamutMatrix,
                    currentColorEngineMode = encoderLook.colorEngineMode,
                    tonePostLut = encoderLook.tonePostLut
                )
                EGLExt.eglPresentationTimeANDROID(eglDisplay, encoderEglSurface, frame.timestampNs)
                EGL14.eglSwapBuffers(eglDisplay, encoderEglSurface)
                lastRawFrameNs = System.nanoTime()

                val restoreSurface = when {
                    eglSurface != EGL14.EGL_NO_SURFACE -> eglSurface
                    pbufferSurface != EGL14.EGL_NO_SURFACE -> pbufferSurface
                    else -> EGL14.EGL_NO_SURFACE
                }
                if (restoreSurface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglMakeCurrent(eglDisplay, restoreSurface, restoreSurface, eglContext)
                }
            }
        }
    }

    private fun drawFrame() {
        if (eglSurface == EGL14.EGL_NO_SURFACE || inputSurfaceTexture == null) return

        inputSurfaceTexture?.updateTexImage()
        inputSurfaceTexture?.getTransformMatrix(transformMatrix)
        val frameTs = inputSurfaceTexture?.timestamp ?: 0L
        val activeGain = resolvePreviewGainForTimestamp(frameTs)

        shaderPipeline.setPreviewGain(activeGain)
        val viewfinderLook = resolveViewfinderLook()
        shaderPipeline.drawFrame(
            targetWidth = width,
            targetHeight = height,
            inputWidth = inputWidth,
            inputHeight = inputHeight,
            inputTextureId = inputTextureId,
            transformMatrix = transformMatrix,
            currentLutSize = viewfinderLook.lutSize,
            currentLogType = viewfinderLook.logType,
            currentGamutMatrix = viewfinderLook.gamutMatrix,
            currentColorEngineMode = viewfinderLook.colorEngineMode,
            focusPeakingEnabled = isFocusPeakingEnabled,
            currentWbPreviewMatrix = currentWbPreviewMatrix,
            previewInputDomain = previewInputDomain,
            tonePostLut = viewfinderLook.tonePostLut
        )
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)

        // Branch 2: Render to MediaCodec Encoder Surface for Motion Photo (never bake focus peaking lines)
        val isRawActive = rawMotionEnabled && ((System.nanoTime() - lastRawFrameNs) < 1_500_000_000L)
        if (!isRawActive && isEncoderActive && encoderEglSurface != EGL14.EGL_NO_SURFACE && encoderWidth > 0 && encoderHeight > 0) {
            EGL14.eglMakeCurrent(eglDisplay, encoderEglSurface, encoderEglSurface, eglContext)
            // Match the viewfinder gain: HDR+ ZSL physically underexposes the sensor, so a
            // 1.0 encoder gain would record a dark Motion Photo. Focus peaking stays off.
            shaderPipeline.setPreviewGain(activeGain)
            val encoderLook = resolveEncoderLook()
            shaderPipeline.drawFrame(
                targetWidth = encoderWidth,
                targetHeight = encoderHeight,
                inputWidth = inputWidth,
                inputHeight = inputHeight,
                inputTextureId = inputTextureId,
                transformMatrix = transformMatrix,
                currentLutSize = encoderLook.lutSize,
                currentLogType = encoderLook.logType,
                currentGamutMatrix = encoderLook.gamutMatrix,
                currentColorEngineMode = encoderLook.colorEngineMode,
                focusPeakingEnabled = false,
                currentWbPreviewMatrix = currentWbPreviewMatrix,
                previewInputDomain = previewInputDomain,
                tonePostLut = encoderLook.tonePostLut
            )
            val frameTimestampNs = System.nanoTime()
            EGLExt.eglPresentationTimeANDROID(eglDisplay, encoderEglSurface, frameTimestampNs)
            EGL14.eglSwapBuffers(eglDisplay, encoderEglSurface)

            // Rebind Viewfinder display surface
            EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
            shaderPipeline.setPreviewGain(activeGain)
        }
    }

    private fun releaseGl() {
        try {
            inputSurfaceTexture?.release()
        } catch (_: Exception) {
        }
        inputSurfaceTexture = null
        shaderPipeline.releaseGlResources()

        if (inputTextureId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(inputTextureId), 0)
            inputTextureId = 0
        }

        if (rawBayerTextureId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(rawBayerTextureId), 0)
            rawBayerTextureId = 0
        }
        currentRawTexWidth = 0
        currentRawTexHeight = 0

        if (rawLscTextureId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(rawLscTextureId), 0)
            rawLscTextureId = 0
        }
        currentLscCols = 0
        currentLscRows = 0

        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (encoderEglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, encoderEglSurface)
                encoderEglSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
            if (pbufferSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, pbufferSurface)
            if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglTerminate(eglDisplay)
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglSurface = EGL14.EGL_NO_SURFACE
        pbufferSurface = EGL14.EGL_NO_SURFACE
        encoderEglSurface = EGL14.EGL_NO_SURFACE
        isEncoderActive = false
        rawMotionEnabled = false
        lastRawFrameNs = 0L
        previewGain = 1.0f
        clearFrameGains()
    }

    companion object {
        fun getGamutMatrix(targetLog: Int): FloatArray = LutGlShaderPipeline.getGamutMatrix(targetLog)

        internal fun resolveSurfaceLook(
            previewEnabled: Boolean,
            isEncoder: Boolean,
            lutSize: Int,
            logType: Int,
            gamutMatrix: FloatArray,
            colorEngineMode: Int,
            tonePostLut: Boolean
        ): ResolvedSurfaceLook {
            return if (isEncoder || previewEnabled) {
                ResolvedSurfaceLook(
                    lutSize = lutSize,
                    logType = logType,
                    gamutMatrix = gamutMatrix,
                    colorEngineMode = colorEngineMode,
                    tonePostLut = tonePostLut
                )
            } else {
                ResolvedSurfaceLook(
                    lutSize = 0,
                    logType = 0,
                    gamutMatrix = LutGlShaderPipeline.IDENTITY_MATRIX_3X3,
                    colorEngineMode = if (colorEngineMode in 0..3) colorEngineMode else 2,
                    tonePostLut = false
                )
            }
        }
    }
}
