package top.maary.darkbag.rawvideo

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.media.Image
import android.util.Log
import top.maary.darkbag.processor.SensorCalibrationHelper
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

class RawVideoSessionManager {
    companion object {
        private const val TAG = "RawVideoSessionManager"
    }

    private var nativeHandle: Long = 0L
    private val isRecording = AtomicBoolean(false)
    private val lscLatched = AtomicBoolean(false)
    private var activeDownsampleMode: Int = 0
    private var audioRecorder: AudioRecorder? = null
    private var currentOutputPath: String? = null
    private var startTimestampNs: Long = 0L
    private var recordedFrames: Int = 0

    val recording: Boolean
        get() = isRecording.get()

    var onLowStorageCallback: (() -> Unit)? = null

    data class RecordingResult(
        val file: File,
        val frameCount: Int,
        val durationMs: Long
    )

    fun startRecording(
        outputPath: String,
        characteristics: CameraCharacteristics,
        initialResult: CaptureResult?,
        targetFps: Float = 24.0f,
        activeLutName: String? = null,
        activeLogName: String? = null,
        orientation: Int = 0,
        targetWidth: Int = 0,
        targetHeight: Int = 0,
        downsampleMode: Int = 0,
        gradingMetadata: FloatArray? = null
    ): Boolean {
        if (isRecording.get()) {
            Log.w(TAG, "Recording already in progress")
            return false
        }

        val rawSizes = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(android.graphics.ImageFormat.RAW_SENSOR)
            ?: characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(android.graphics.ImageFormat.RAW10)
        val selectedSize = rawSizes?.firstOrNull() ?: characteristics.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        val width = if (targetWidth > 0) targetWidth else (selectedSize?.width ?: 1920)
        val height = if (targetHeight > 0) targetHeight else (selectedSize?.height ?: 1080)

        val cfaArrangement = characteristics.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT) ?: 0
        val cfaPattern = when (cfaArrangement) {
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB -> RawVideoNative.CFA_RGGB
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG -> RawVideoNative.CFA_GRBG
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG -> RawVideoNative.CFA_GBRG
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR -> RawVideoNative.CFA_BGGR
            else -> RawVideoNative.CFA_RGGB
        }

        val whiteLevel = characteristics.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL) ?: 1023
        val blackLevelPattern = characteristics.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN)
        val blackLevelArray = FloatArray(4) { idx ->
            blackLevelPattern?.getOffsetForIndex(idx % 2, idx / 2)?.toFloat() ?: 64.0f
        }

        val colorMatrix1 = FloatArray(9) { 0f }
        val cm1 = characteristics.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM1)
        if (cm1 != null) {
            for (r in 0 until 3) {
                for (c in 0 until 3) {
                    val rational = cm1.getElement(c, r)
                    colorMatrix1[r * 3 + c] = rational.numerator.toFloat() / rational.denominator.toFloat()
                }
            }
        } else {
            colorMatrix1[0] = 1f; colorMatrix1[4] = 1f; colorMatrix1[8] = 1f
        }

        val colorMatrix2 = FloatArray(9) { 0f }
        val cm2 = characteristics.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM2)
        if (cm2 != null) {
            for (r in 0 until 3) {
                for (c in 0 until 3) {
                    val rational = cm2.getElement(c, r)
                    colorMatrix2[r * 3 + c] = rational.numerator.toFloat() / rational.denominator.toFloat()
                }
            }
        } else {
            System.arraycopy(colorMatrix1, 0, colorMatrix2, 0, 9)
        }

        val forwardMatrix1 = FloatArray(9) { 0f }
        val fm1 = characteristics.get(CameraCharacteristics.SENSOR_FORWARD_MATRIX1)
        if (fm1 != null) {
            for (r in 0 until 3) {
                for (c in 0 until 3) {
                    val rational = fm1.getElement(c, r)
                    forwardMatrix1[r * 3 + c] = rational.numerator.toFloat() / rational.denominator.toFloat()
                }
            }
        }

        val forwardMatrix2 = FloatArray(9) { 0f }
        val fm2 = characteristics.get(CameraCharacteristics.SENSOR_FORWARD_MATRIX2)
        if (fm2 != null) {
            for (r in 0 until 3) {
                for (c in 0 until 3) {
                    val rational = fm2.getElement(c, r)
                    forwardMatrix2[r * 3 + c] = rational.numerator.toFloat() / rational.denominator.toFloat()
                }
            }
        } else if (fm1 != null) {
            System.arraycopy(forwardMatrix1, 0, forwardMatrix2, 0, 9)
        }

        val calibrationIlluminant1 = characteristics.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1) ?: 21
        val calibrationIlluminant2 = (characteristics.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2) ?: 17).toInt()
        val baselineExposure = 0.0f
        val make = android.os.Build.MANUFACTURER
        val model = android.os.Build.MODEL

        val neutralPoint = FloatArray(3) { 1.0f }
        val np = initialResult?.get(CaptureResult.SENSOR_NEUTRAL_COLOR_POINT)
        if (np != null && np.size >= 3 && np[0].numerator > 0 && np[1].numerator > 0 && np[2].numerator > 0) {
            neutralPoint[0] = np[0].numerator.toFloat() / np[0].denominator.toFloat()
            neutralPoint[1] = np[1].numerator.toFloat() / np[1].denominator.toFloat()
            neutralPoint[2] = np[2].numerator.toFloat() / np[2].denominator.toFloat()
        } else {
            val wbGains = initialResult?.get(CaptureResult.COLOR_CORRECTION_GAINS)
            if (wbGains != null && wbGains.red > 0.1f && wbGains.blue > 0.1f) {
                val gAvg = (wbGains.greenEven + wbGains.greenOdd) * 0.5f
                neutralPoint[0] = 1.0f / (wbGains.red / gAvg)
                neutralPoint[1] = 1.0f
                neutralPoint[2] = 1.0f / (wbGains.blue / gAvg)
            } else {
                // Typical smartphone daylight neutral point fallback (prevents green cast)
                neutralPoint[0] = 0.50f
                neutralPoint[1] = 1.00f
                neutralPoint[2] = 0.60f
            }
        }

        nativeHandle = RawVideoNative.nativeStartRecording(
            outputPath = outputPath,
            width = width,
            height = height,
            bitDepth = 10,
            cfaPattern = cfaPattern,
            fps = targetFps,
            compressionType = RawVideoNative.COMPRESSION_NEON_DPCM_LZ4,
            audioSampleRate = 48000,
            audioChannels = 1,
            audioBitDepth = 16,
            whiteLevel = whiteLevel,
            blackLevel = blackLevelArray,
            colorMatrix1 = colorMatrix1,
            colorMatrix2 = colorMatrix2,
            forwardMatrix1 = forwardMatrix1,
            forwardMatrix2 = forwardMatrix2,
            neutralPoint = neutralPoint,
            lutName = activeLutName,
            logName = activeLogName,
            orientation = orientation,
            calibrationIlluminant1 = calibrationIlluminant1,
            calibrationIlluminant2 = calibrationIlluminant2,
            baselineExposure = baselineExposure,
            make = make,
            model = model,
            downsampleMode = downsampleMode,
            gradingMetadata = gradingMetadata
        )

        if (nativeHandle == 0L) {
            Log.e(TAG, "Failed to start native raw video recorder")
            return false
        }

        currentOutputPath = outputPath
        recordedFrames = 0
        startTimestampNs = System.nanoTime()
        activeDownsampleMode = downsampleMode
        lscLatched.set(false)
        latchLensShadingIfAvailable(nativeHandle, initialResult, downsampleMode, selectedSize?.width ?: width, selectedSize?.height ?: height)

        // Start synchronized audio recorder
        audioRecorder = AudioRecorder(sampleRate = 48000) { pcmBuffer, size, timestampNs, sampleCount ->
            if (nativeHandle != 0L && isRecording.get()) {
                RawVideoNative.nativePushAudioPacket(
                    handle = nativeHandle,
                    pcmBuffer = pcmBuffer,
                    pcmSize = size,
                    timestampNs = timestampNs,
                    sampleCount = sampleCount
                )
            }
        }.apply { start() }

        isRecording.set(true)
        Log.i(TAG, "Raw video recording started: $outputPath (${width}x${height} @ ${targetFps}fps, orient=$orientation, downsampleMode=$downsampleMode)")
        return true
    }

    fun onRawImageAvailable(image: Image, result: CaptureResult?): Boolean {
        if (!isRecording.get() || nativeHandle == 0L) {
            image.close()
            return false
        }

        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val dataSize = buffer.remaining()
            val width = image.width
            val height = image.height
            val rowStride = plane.rowStride

            val timestampNs = result?.get(CaptureResult.SENSOR_TIMESTAMP) ?: System.nanoTime()
            val exposureTimeNs = result?.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 10_000_000L
            val iso = result?.get(CaptureResult.SENSOR_SENSITIVITY) ?: 100
            val fNumber = result?.get(CaptureResult.LENS_APERTURE) ?: 0.0f
            val focalLength = result?.get(CaptureResult.LENS_FOCAL_LENGTH) ?: 0.0f

            val neutralPoint = FloatArray(3) { 1.0f }
            val np = result?.get(CaptureResult.SENSOR_NEUTRAL_COLOR_POINT)
            if (np != null && np.size >= 3 && np[0].numerator > 0 && np[1].numerator > 0 && np[2].numerator > 0) {
                neutralPoint[0] = np[0].numerator.toFloat() / np[0].denominator.toFloat()
                neutralPoint[1] = np[1].numerator.toFloat() / np[1].denominator.toFloat()
                neutralPoint[2] = np[2].numerator.toFloat() / np[2].denominator.toFloat()
            } else {
                val wbGains = result?.get(CaptureResult.COLOR_CORRECTION_GAINS)
                if (wbGains != null && wbGains.red > 0.1f && wbGains.blue > 0.1f) {
                    val gAvg = (wbGains.greenEven + wbGains.greenOdd) * 0.5f
                    neutralPoint[0] = 1.0f / (wbGains.red / gAvg)
                    neutralPoint[1] = 1.0f
                    neutralPoint[2] = 1.0f / (wbGains.blue / gAvg)
                } else {
                    neutralPoint[0] = 0.50f
                    neutralPoint[1] = 1.00f
                    neutralPoint[2] = 0.60f
                }
            }

            if (!lscLatched.get() && result != null) {
                latchLensShadingIfAvailable(nativeHandle, result, activeDownsampleMode, width, height)
            }

            val pushed = RawVideoNative.nativePushVideoFrame(
                handle = nativeHandle,
                bayerBuffer = buffer,
                dataSize = dataSize,
                width = width,
                height = height,
                rowStride = rowStride,
                timestampNs = timestampNs,
                exposureTimeNs = exposureTimeNs,
                iso = iso,
                neutralColorPoint = neutralPoint,
                fNumber = fNumber,
                focalLength = focalLength
            )

            if (pushed) {
                recordedFrames++
                if (recordedFrames % 30 == 0) {
                    val outPath = currentOutputPath
                    if (outPath != null) {
                        val file = File(outPath)
                        if (file.usableSpace in 1 until 500L * 1024 * 1024) {
                            Log.w(TAG, "Low disk space (< 500MB), invoking onLowStorageCallback")
                            onLowStorageCallback?.invoke()
                        }
                    }
                }
            }
            return pushed
        } catch (e: Exception) {
            Log.e(TAG, "Error pushing raw video frame", e)
            return false
        } finally {
            image.close()
        }
    }

    fun stopRecording(): RecordingResult? {
        isRecording.set(false)
        onLowStorageCallback = null

        val handle = nativeHandle
        if (handle == 0L) {
            return null
        }
        nativeHandle = 0L

        audioRecorder?.stop()
        audioRecorder = null

        val success = RawVideoNative.nativeStopRecording(handle)

        val path = currentOutputPath
        currentOutputPath = null
        val durationMs = (System.nanoTime() - startTimestampNs) / 1_000_000L

        if (success && path != null) {
            val file = File(path)
            if (recordedFrames < 3 || durationMs < 500) {
                Log.w(TAG, "Recording too short ($recordedFrames frames, $durationMs ms), discarding file: ${file.absolutePath}")
                try { file.delete() } catch (_: Exception) {}
                return null
            }
            Log.i(TAG, "Raw video saved: ${file.absolutePath} ($recordedFrames frames, $durationMs ms)")
            return RecordingResult(file, recordedFrames, durationMs)
        }
        return null
    }

    private fun latchLensShadingIfAvailable(
        handle: Long,
        result: CaptureResult?,
        downsampleMode: Int,
        srcW: Int,
        srcH: Int
    ) {
        if (result == null || handle == 0L || lscLatched.get()) return
        val (rawLsc, rows, cols) = SensorCalibrationHelper.extractLensShading(result)
        if (rawLsc == null || rows < 2 || cols < 2) return

        val finalLsc = resampleLscForDownsample(rawLsc, rows, cols, downsampleMode, srcW, srcH)
        RawVideoNative.nativeSetRecordingLsc(handle, finalLsc, rows, cols)
        lscLatched.set(true)
    }

    private fun resampleLscForDownsample(
        lsc: FloatArray,
        rows: Int,
        cols: Int,
        downsampleMode: Int,
        srcW: Int,
        srcH: Int
    ): FloatArray {
        if (srcW <= 0 || srcH <= 0) return lsc
        var startX = 0
        var startY = 0
        var effW = srcW
        var effH = srcH

        when (downsampleMode) {
            RawVideoNative.DOWNSAMPLE_CROP_4K -> {
                effW = minOf(3840, srcW) and 1.inv()
                effH = minOf(2160, srcH) and 1.inv()
                startX = ((srcW - effW) / 2) and 1.inv()
                startY = ((srcH - effH) / 2) and 1.inv()
            }
            RawVideoNative.DOWNSAMPLE_BINNING_1080P -> {
                if (srcW >= 3840 && srcH >= 2160) {
                    val cropStartXb = ((srcW / 2 - 1920) / 2) and 1.inv()
                    val cropStartYb = ((srcH / 2 - 1080) / 2) and 1.inv()
                    startX = cropStartXb * 2
                    startY = cropStartYb * 2
                    effW = 3840
                    effH = 2160
                } else if (srcW >= 1920 && srcH >= 1080) {
                    effW = 1920
                    effH = 1080
                    startX = ((srcW - effW) / 2) and 1.inv()
                    startY = ((srcH - effH) / 2) and 1.inv()
                }
            }
            else -> return lsc
        }

        if (startX == 0 && startY == 0 && effW >= srcW - 1 && effH >= srcH - 1) {
            return lsc
        }

        val u0 = startX.toFloat() / srcW.toFloat()
        val u1 = (startX + effW).toFloat() / srcW.toFloat()
        val v0 = startY.toFloat() / srcH.toFloat()
        val v1 = (startY + effH).toFloat() / srcH.toFloat()

        val gridSize = rows * cols
        val out = FloatArray(4 * gridSize)
        for (ch in 0 until 4) {
            val srcOff = ch * gridSize
            for (r in 0 until rows) {
                val nv = v0 + (v1 - v0) * (r.toFloat() / (rows - 1).toFloat())
                val fy = (nv.coerceIn(0f, 1f)) * (rows - 1)
                val y0 = fy.toInt().coerceIn(0, rows - 1)
                val y1 = (y0 + 1).coerceAtMost(rows - 1)
                val wy = fy - y0
                for (c in 0 until cols) {
                    val nu = u0 + (u1 - u0) * (c.toFloat() / (cols - 1).toFloat())
                    val fx = (nu.coerceIn(0f, 1f)) * (cols - 1)
                    val x0 = fx.toInt().coerceIn(0, cols - 1)
                    val x1 = (x0 + 1).coerceAtMost(cols - 1)
                    val wx = fx - x0
                    val c00 = lsc[srcOff + y0 * cols + x0]
                    val c01 = lsc[srcOff + y0 * cols + x1]
                    val c10 = lsc[srcOff + y1 * cols + x0]
                    val c11 = lsc[srcOff + y1 * cols + x1]
                    val top = c00 + (c01 - c00) * wx
                    val bot = c10 + (c11 - c10) * wx
                    out[srcOff + r * cols + c] = top + (bot - top) * wy
                }
            }
        }
        return out
    }
}
