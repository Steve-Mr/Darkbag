package top.maary.darkbag.rawvideo

import android.content.Context
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import kotlinx.coroutines.*
import top.maary.darkbag.models.ColorLook
import top.maary.darkbag.models.EditConfig
import top.maary.darkbag.models.NativeColorLookParams
import top.maary.darkbag.models.toColorLook
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/** Confined to the playback render thread: resolving user LUTs can access the file system. */
internal class RawVideoPlaybackLook(private val context: Context) {
    private var cached: Pair<ColorLook, NativeColorLookParams>? = null

    fun resolve(config: EditConfig?, headerLog: String?, headerLut: String?): NativeColorLookParams {
        val look = config?.toColorLook() ?: rawVideoLook(headerLog, headerLut)
        return resolveForLook(look, config?.colorEngineMode ?: 0)
    }

    fun resolve(config: EditConfig?, header: RawVideoNative.Header): NativeColorLookParams {
        val effectiveConfig = config ?: header.toRawVideoEditConfig()
        return resolveForLook(effectiveConfig.toColorLook(), effectiveConfig.colorEngineMode)
    }

    private fun resolveForLook(look: ColorLook, fallbackEngine: Int): NativeColorLookParams {
        cached?.let { (previous, params) -> if (previous == look) return params }
        val native = look.toNativeParams(context, fallbackStandardEngine = fallbackEngine)
        // RAWVID uses -1 for disabled Log, while the still-image pipeline uses 0.
        val targetLog = when (look) {
            is ColorLook.ModernFilm -> 3
            ColorLook.Everyday, is ColorLook.LogLut -> if (native.targetLogIndex > 0) native.targetLogIndex else -1
            is ColorLook.Standard -> -1
        }
        val params = native.copy(targetLogIndex = targetLog)
        cached = look to params
        return params
    }
}

class RawVideoPlayer(
    private val context: Context,
    private val onFrameRendered: (Bitmap, Int) -> Unit,
    private val onPlaybackStateChanged: (isPlaying: Boolean) -> Unit
) {
    companion object {
        private const val TAG = "RawVideoPlayer"
    }

    private var nativeHandle: Long = 0L
    private var header: RawVideoNative.Header? = null
    private var totalFrames: Int = 0
    private var currentFrameIndex: Int = 0

    private val isPlaying = AtomicBoolean(false)
    val isPlayingVideo: Boolean
        get() = isPlaying.get()
    private var playbackJob: Job? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private var audioTrack: AudioTrack? = null
    @Volatile
    private var currentEditConfig: EditConfig? = null

    private var frameBuffer: ByteBuffer? = null
    private var renderBitmap: Bitmap? = null
    private var currentPfd: ParcelFileDescriptor? = null
    private var audioJob: Job? = null

    private val frameMeta = LongArray(8)
    private val playbackLook = RawVideoPlaybackLook(context)

    private var glRendererHandle: Long = 0L
    private var currentSurface: android.view.Surface? = null
    private val readerLock = Any()

    @Volatile
    private var renderExecutor: java.util.concurrent.ExecutorService = createRenderExecutor()
    @Volatile
    private var renderDispatcher: CoroutineDispatcher = renderExecutor.asCoroutineDispatcher()

    private fun createRenderExecutor(): java.util.concurrent.ExecutorService {
        return java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "DarkbagRawVideoGLRenderThread")
        }
    }

    private fun ensureRenderExecutor(): java.util.concurrent.ExecutorService {
        var exec = renderExecutor
        if (exec.isShutdown || exec.isTerminated) {
            exec = createRenderExecutor()
            renderExecutor = exec
            renderDispatcher = exec.asCoroutineDispatcher()
        }
        return exec
    }

    private fun safeExecuteRender(block: () -> Unit) {
        try {
            ensureRenderExecutor().execute(block)
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            Log.w(TAG, "Render execution rejected", e)
        }
    }

    val isVideoLoaded: Boolean
        get() = nativeHandle != 0L

    val frameCount: Int
        get() = totalFrames

    val currentFrame: Int
        get() = currentFrameIndex

    val orientation: Int
        get() = header?.orientation ?: 0

    val fps: Float
        get() = header?.fps ?: 24.0f

    fun setSurface(surface: android.view.Surface?) {
        currentSurface = surface
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R && surface != null && surface.isValid) {
            try {
                val fps = header?.fps?.takeIf { it > 0 } ?: 24.0f
                surface.setFrameRate(
                    fps,
                    android.view.Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                    android.view.Surface.CHANGE_FRAME_RATE_ALWAYS
                )
            } catch (_: Exception) {
                // Ignore if device platform does not support dynamic framerate switching
            }
        }
        if (glRendererHandle == 0L && surface != null) {
            glRendererHandle = RawVideoNative.nativeCreateGLRenderer()
        }
        if (glRendererHandle != 0L) {
            RawVideoNative.nativeSetGLSurface(glRendererHandle, surface)
        }
        if (!isPlaying.get() && isVideoLoaded) {
            safeExecuteRender {
                renderFrame(currentFrameIndex)
            }
        }
    }

    private fun closeCurrentVideo() {
        isPlaying.set(false)
        val pJob = playbackJob
        val aJob = audioJob
        playbackJob = null
        audioJob = null
        runBlocking {
            try { pJob?.cancelAndJoin() } catch (_: Exception) {}
            try { aJob?.cancelAndJoin() } catch (_: Exception) {}
        }
        audioTrack?.pause()
        onPlaybackStateChanged(false)

        val handleToClose: Long
        synchronized(readerLock) {
            handleToClose = nativeHandle
            nativeHandle = 0L
        }
        if (handleToClose != 0L) {
            RawVideoNative.nativeCloseReader(handleToClose)
        }
        try {
            currentPfd?.close()
        } catch (e: Exception) {
            Log.w(TAG, "Error closing pfd", e)
        }
        currentPfd = null
        audioTrack?.release()
        audioTrack = null
        renderBitmap = null
        frameBuffer = null
        header = null
        currentEditConfig = null
        totalFrames = 0
    }

    fun load(uri: Uri): Boolean {
        closeCurrentVideo()

        try {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return false
            currentPfd = pfd
            val fd = pfd.fd

            nativeHandle = RawVideoNative.nativeOpenReaderFd(fd)
            if (nativeHandle == 0L) {
                Log.e(TAG, "Failed to open raw video via fd: $uri (fd=$fd)")
                closeCurrentVideo()
                return false
            }

            header = RawVideoNative.readHeader(nativeHandle)
            totalFrames = RawVideoNative.nativeGetFrameCount(nativeHandle)
            if (header == null || totalFrames <= 0) {
                Log.e(TAG, "Failed to read header or empty frames: $uri")
                closeCurrentVideo()
                return false
            }

            val w = header!!.width
            val h = header!!.height
            val orient = header!!.orientation
            val swapDims = (orient == 90 || orient == 270)
            val bmpW = if (swapDims) h else w
            val bmpH = if (swapDims) w else h
            frameBuffer = ByteBuffer.allocateDirect(w * h * 2)
            renderBitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)

            // Setup audio track
            val sampleRate = header!!.audioSampleRate.takeIf { it > 0 } ?: 48000
            val channelConfig = if (header!!.audioChannels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
            val minBuf = AudioTrack.getMinBufferSize(sampleRate, channelConfig, AudioFormat.ENCODING_PCM_16BIT)
            if (minBuf > 0) {
                audioTrack = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(channelConfig)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .build()
            }

            // Render first frame immediately on render thread
            currentFrameIndex = 0
            safeExecuteRender {
                renderFrame(0)
            }

            Log.i(TAG, "RawVideoPlayer loaded ($w x $h, $totalFrames frames @ ${header!!.fps} fps)")
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Error loading raw video player", e)
            closeCurrentVideo()
            return false
        }
    }

    fun play() {
        if (!isVideoLoaded || isPlaying.get()) return

        isPlaying.set(true)
        audioTrack?.play()
        onPlaybackStateChanged(true)

        val fps = header?.fps?.takeIf { it > 0 } ?: 24.0f
        val frameIntervalNs = (1_000_000_000.0 / fps).toLong()

        playbackJob = CoroutineScope(renderDispatcher).launch {
            var nextFrameTimeNs = System.nanoTime()
            while (isPlaying.get()) {
                val startNs = System.nanoTime()

                renderFrame(currentFrameIndex)

                nextFrameTimeNs += frameIntervalNs
                val nowNs = System.nanoTime()
                val sleepNs = nextFrameTimeNs - nowNs

                if (sleepNs > 0) {
                    val sleepMs = sleepNs / 1_000_000L
                    if (sleepMs > 0) {
                        delay(sleepMs)
                    }
                    currentFrameIndex = (currentFrameIndex + 1) % totalFrames
                } else {
                    // Frame rendering took longer than frameIntervalNs:
                    // Drop lagging frames to keep pace with real time and audio clock
                    val behindNs = -sleepNs
                    val framesToSkip = ((behindNs / frameIntervalNs).toInt() + 1).coerceAtMost(totalFrames - 1)
                    currentFrameIndex = (currentFrameIndex + framesToSkip) % totalFrames
                    nextFrameTimeNs = nowNs + frameIntervalNs
                }
            }
        }

        // Stream audio packets from container to AudioTrack
        if (audioTrack != null) {
            audioJob = CoroutineScope(Dispatchers.IO).launch {
                val audioBuf = ByteBuffer.allocateDirect(65536)
                val tempBytes = ByteArray(65536)
                var packetIndex = 0
                try {
                    while (isPlaying.get()) {
                        audioBuf.clear()
                        val read = synchronized(readerLock) {
                            if (nativeHandle == 0L) -1
                            else RawVideoNative.nativeReadAudioPacket(nativeHandle, packetIndex, audioBuf)
                        }
                        if (read <= 0) {
                            if (packetIndex == 0) break // No audio packets at all
                            packetIndex = 0 // Loop audio with video
                            continue
                        }
                        audioBuf.position(0)
                        audioBuf.get(tempBytes, 0, read)
                        try {
                            audioTrack?.write(tempBytes, 0, read)
                        } catch (e: Exception) {
                            Log.w(TAG, "AudioTrack write failed or track closed", e)
                            break
                        }
                        packetIndex++
                    }
                } catch (_: CancellationException) {
                    // Normal coroutine cancellation
                } catch (e: Exception) {
                    Log.w(TAG, "Exception in audio playback job", e)
                }
            }
        }
    }

    fun pause() {
        if (!isPlaying.getAndSet(false)) return
        playbackJob?.cancel()
        playbackJob = null
        audioJob?.cancel()
        audioJob = null
        audioTrack?.pause()
        onPlaybackStateChanged(false)
    }

    fun togglePlayPause() {
        if (isPlaying.get()) {
            pause()
        } else {
            play()
        }
    }

    fun seekTo(frameIndex: Int) {
        if (!isVideoLoaded || totalFrames <= 0) return
        currentFrameIndex = frameIndex.coerceIn(0, totalFrames - 1)
        safeExecuteRender {
            renderFrame(currentFrameIndex)
        }
    }

    fun updateAdjustments(editConfig: EditConfig?) {
        currentEditConfig = editConfig
        if (!isPlaying.get() && isVideoLoaded) {
            safeExecuteRender {
                renderFrame(currentFrameIndex)
            }
        }
    }

    private fun renderFrame(frameIdx: Int) {
        val hdr = header ?: return
        val buf = frameBuffer ?: return
        val bmp = renderBitmap ?: return

        val readBytes = synchronized(readerLock) {
            if (nativeHandle == 0L) -1
            else {
                buf.clear()
                RawVideoNative.nativeReadFrame(nativeHandle, frameIdx, frameMeta, buf)
            }
        }
        if (readBytes > 0) {
            val effectiveConfig = currentEditConfig ?: hdr.toRawVideoEditConfig()
            val color = playbackLook.resolve(effectiveConfig, hdr)
            val isFilm = effectiveConfig.toColorLook() is ColorLook.ModernFilm
            val gradingParams = effectiveConfig.toRawVideoRenderGrading(
                colorEngineMode = color.colorEngineMode,
                tonePostLut = isFilm
            )
            val exposure = effectiveConfig.exposure
            val contrast = effectiveConfig.contrast
            val saturation = effectiveConfig.saturation
            val wl = hdr.whiteLevel.takeIf { it > 0 } ?: 1023
            val bl = hdr.blackLevel.firstOrNull() ?: 64f
            val frameNeutral = RawVideoNative.extractFrameNeutralPoint(frameMeta, hdr.neutralPoint)

            // 1. Fast GPU direct-to-surface rendering if Surface is available
            val surf = currentSurface
            if (glRendererHandle != 0L && surf != null && surf.isValid) {
                val rendered = RawVideoNative.nativeRenderGLFrame(
                    rendererHandle = glRendererHandle,
                    bayerBuffer = buf,
                    width = hdr.width,
                    height = hdr.height,
                    orientation = hdr.orientation,
                    cfaPattern = hdr.cfaPattern,
                    whiteLevel = wl,
                    blackLevels = hdr.blackLevel,
                    neutralPoint = frameNeutral,
                    forwardMatrix1 = hdr.forwardMatrix1,
                    forwardMatrix2 = hdr.forwardMatrix2,
                    colorMatrix1 = hdr.colorMatrix1,
                    colorMatrix2 = hdr.colorMatrix2,
                    calibIllum1 = hdr.calibrationIlluminant1,
                    calibIllum2 = hdr.calibrationIlluminant2,
                    lscMap = hdr.lscMap,
                    lscRows = hdr.lscRows,
                    lscCols = hdr.lscCols,
                    targetLog = color.targetLogIndex,
                    lutPath = color.lutPath,
                    exposure = exposure,
                    contrast = contrast,
                    saturation = saturation,
                    gradingParams = gradingParams,
                    filmParams = color.filmParams
                )
                if (rendered) {
                    return
                }
            }

            // 2. CPU fallback to Bitmap
            val debayered = RawVideoNative.nativeDebayerFrameToBitmap(
                bayerBuffer = buf,
                width = hdr.width,
                height = hdr.height,
                orientation = hdr.orientation,
                cfaPattern = hdr.cfaPattern,
                whiteLevel = wl,
                blackLevel = bl,
                neutralPoint = frameNeutral,
                forwardMatrix1 = hdr.forwardMatrix1,
                forwardMatrix2 = hdr.forwardMatrix2,
                calibIllum1 = hdr.calibrationIlluminant1,
                calibIllum2 = hdr.calibrationIlluminant2,
                targetLog = color.targetLogIndex,
                lutPath = color.lutPath,
                exposure = exposure,
                contrast = contrast,
                saturation = saturation,
                outBitmap = bmp,
                blackLevels = hdr.blackLevel,
                colorMatrix1 = hdr.colorMatrix1,
                colorMatrix2 = hdr.colorMatrix2,
                lscMap = hdr.lscMap,
                lscRows = hdr.lscRows,
                lscCols = hdr.lscCols,
                gradingParams = gradingParams,
                filmParams = color.filmParams
            )

            if (debayered) {
                mainHandler.post {
                    onFrameRendered(bmp, frameIdx)
                }
            }
        }
    }

    fun release() {
        closeCurrentVideo()
        val handle = glRendererHandle
        glRendererHandle = 0L
        if (handle != 0L) {
            safeExecuteRender {
                RawVideoNative.nativeDestroyGLRenderer(handle)
            }
        }
        currentSurface = null
        try {
            renderExecutor.shutdown()
        } catch (e: Exception) {
            Log.w(TAG, "Error shutting down renderExecutor", e)
        }
    }
}
