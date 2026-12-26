package top.maary.darkbag.rawvideo

import android.graphics.Bitmap
import java.nio.ByteBuffer

object RawVideoNative {
    init {
        try {
            System.loadLibrary("native-lib")
        } catch (_: UnsatisfiedLinkError) {
        }
    }

    const val CFA_RGGB = 0
    const val CFA_GRBG = 1
    const val CFA_GBRG = 2
    const val CFA_BGGR = 3

    const val COMPRESSION_NONE = 0
    const val COMPRESSION_NEON_DPCM_LZ4 = 1

    const val DOWNSAMPLE_NONE = 0
    const val DOWNSAMPLE_CROP_4K = 1
    const val DOWNSAMPLE_BINNING_1080P = 2
    const val DOWNSAMPLE_BINNING_2K_OPEN_GATE_4_3 = 3

    const val GRADING_FLAG_EXTENDED = 1 shl 0
    const val GRADING_FLAG_COLOR_ENGINE = 1 shl 1
    const val GRADING_FLAG_FILM_RECIPE = 1 shl 2
    const val GRADING_FLAG_WB = 1 shl 3
    const val GRADING_FLAG_HSWB = 1 shl 4

    const val HEADER_GRADING_FLOAT_COUNT = 18
    const val RENDER_GRADING_FLOAT_COUNT = 13

    data class Header(
        val width: Int,
        val height: Int,
        val bitDepth: Int,
        val cfaPattern: Int,
        val fps: Float,
        val compressionType: Int,
        val audioSampleRate: Int,
        val audioChannels: Int,
        val whiteLevel: Int,
        val blackLevel: FloatArray,
        val neutralPoint: FloatArray,
        val activeLutName: String,
        val activeLogName: String,
        val frameCount: Int,
        val orientation: Int = 0,
        val calibrationIlluminant1: Int = 21,
        val calibrationIlluminant2: Int = 17,
        val baselineExposure: Float = 0.0f,
        val exposure: Float = 0.0f,
        val contrast: Float = 0.0f,
        val saturation: Float = 0.0f,
        val colorMatrix1: FloatArray = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f),
        val colorMatrix2: FloatArray = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f),
        val forwardMatrix1: FloatArray = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f),
        val forwardMatrix2: FloatArray = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f),
        val make: String = "",
        val model: String = "",
        val lscMap: FloatArray? = null,
        val lscRows: Int = 0,
        val lscCols: Int = 0,
        val gradingFlags: Int = 0,
        val colorEngineMode: Int = 0,
        val filmStock: Int = 0,
        val filmViewMode: Int = 0,
        val filmExposureEv: Float = 0.0f,
        val filmGrainScale: Float = 1.0f,
        val filmHalationScale: Float = 1.0f,
        val highlights: Float = 0.0f,
        val shadows: Float = 0.0f,
        val whites: Float = 0.0f,
        val blacks: Float = 0.0f,
        val wbMode: Int = 0,
        val wbTempOffset: Float = 0.0f,
        val wbTintOffset: Float = 0.0f,
        val wbManualTempK: Float = 5500.0f
    )

    data class FrameMetadata(
        val timestampNs: Long,
        val exposureTimeNs: Long,
        val iso: Int,
        val fNumber: Float = 0.0f,
        val focalLength: Float = 0.0f
    )

    external fun nativeStartRecording(
        outputPath: String,
        width: Int,
        height: Int,
        bitDepth: Int,
        cfaPattern: Int,
        fps: Float,
        compressionType: Int,
        audioSampleRate: Int,
        audioChannels: Int,
        audioBitDepth: Int,
        whiteLevel: Int,
        blackLevel: FloatArray?,
        colorMatrix1: FloatArray?,
        colorMatrix2: FloatArray?,
        forwardMatrix1: FloatArray?,
        forwardMatrix2: FloatArray?,
        neutralPoint: FloatArray?,
        lutName: String?,
        logName: String?,
        orientation: Int = 0,
        calibrationIlluminant1: Int = 21,
        calibrationIlluminant2: Int = 17,
        baselineExposure: Float = 0.0f,
        make: String? = null,
        model: String? = null,
        downsampleMode: Int = 0,
        gradingMetadata: FloatArray? = null
    ): Long

    external fun nativePushVideoFrame(
        handle: Long,
        bayerBuffer: ByteBuffer,
        dataSize: Int,
        width: Int,
        height: Int,
        rowStride: Int,
        timestampNs: Long,
        exposureTimeNs: Long,
        iso: Int,
        neutralColorPoint: FloatArray?,
        fNumber: Float = 0.0f,
        focalLength: Float = 0.0f
    ): Boolean

    external fun nativePushAudioPacket(
        handle: Long,
        pcmBuffer: ByteBuffer,
        pcmSize: Int,
        timestampNs: Long,
        sampleCount: Int
    ): Boolean

    external fun nativeSetRecordingLsc(
        handle: Long,
        lscMap: FloatArray,
        rows: Int,
        cols: Int
    )

    external fun nativeStopRecording(handle: Long): Boolean

    external fun nativeOpenReader(filePath: String): Long
    external fun nativeOpenReaderFd(fd: Int): Long

    external fun nativeGetHeader(
        handle: Long,
        intParams: IntArray, // [width, height, bitDepth, cfaPattern, compressionType, audioSampleRate, audioChannels, whiteLevel, frameCount, orientation, calibIllum1, calibIllum2, lscRows?, lscCols?]
        floatParams: FloatArray, // [fps, bl0..3, np0..2, baselineExposure, cm1(9), cm2(9), fm1(9), fm2(9)]
        stringParams: Array<String?> // [activeLutName, activeLogName, make, model]
    ): Boolean

    external fun nativeGetLensShadingMap(handle: Long): FloatArray?

    external fun nativeGetFrameCount(handle: Long): Int

    external fun nativeReadFrame(
        handle: Long,
        frameIndex: Int,
        outMetadata: LongArray, // [timestampNs, exposureTimeNs, iso, fNumberBits, focalLengthBits]
        outByteBuffer: ByteBuffer
    ): Int

    external fun nativeReadAudioPacket(
        handle: Long,
        packetIndex: Int,
        outByteBuffer: ByteBuffer
    ): Int

    external fun nativeCloseReader(handle: Long)

    private external fun nativeDebayerFrameToBitmapImpl(
        bayerBuffer: ByteBuffer,
        width: Int,
        height: Int,
        orientation: Int,
        cfaPattern: Int,
        whiteLevel: Int,
        blackLevel: Float,
        blackLevels: FloatArray?,
        neutralPoint: FloatArray?,
        forwardMatrix1: FloatArray?,
        forwardMatrix2: FloatArray?,
        colorMatrix1: FloatArray?,
        colorMatrix2: FloatArray?,
        calibIllum1: Int,
        calibIllum2: Int,
        lscMap: FloatArray?,
        lscRows: Int,
        lscCols: Int,
        targetLog: Int,
        lutPath: String?,
        exposure: Float,
        contrast: Float,
        saturation: Float,
        outBitmap: Bitmap,
        gradingParams: FloatArray? = null,
        filmParams: FloatArray? = null
    ): Boolean

    fun nativeDebayerFrameToBitmap(
        bayerBuffer: ByteBuffer,
        width: Int,
        height: Int,
        orientation: Int = 0,
        cfaPattern: Int,
        whiteLevel: Int,
        blackLevel: Float,
        neutralPoint: FloatArray?,
        forwardMatrix1: FloatArray? = null,
        forwardMatrix2: FloatArray? = null,
        calibIllum1: Int = 21,
        calibIllum2: Int = 17,
        targetLog: Int = -1,
        lutPath: String? = null,
        exposure: Float = 0.0f,
        contrast: Float = 0.0f,
        saturation: Float = 0.0f,
        outBitmap: Bitmap,
        blackLevels: FloatArray? = null,
        colorMatrix1: FloatArray? = null,
        colorMatrix2: FloatArray? = null,
        lscMap: FloatArray? = null,
        lscRows: Int = 0,
        lscCols: Int = 0,
        gradingParams: FloatArray? = null,
        filmParams: FloatArray? = null
    ): Boolean = nativeDebayerFrameToBitmapImpl(
        bayerBuffer = bayerBuffer,
        width = width,
        height = height,
        orientation = orientation,
        cfaPattern = cfaPattern,
        whiteLevel = whiteLevel,
        blackLevel = blackLevel,
        blackLevels = blackLevels,
        neutralPoint = neutralPoint,
        forwardMatrix1 = forwardMatrix1,
        forwardMatrix2 = forwardMatrix2,
        colorMatrix1 = colorMatrix1,
        colorMatrix2 = colorMatrix2,
        calibIllum1 = calibIllum1,
        calibIllum2 = calibIllum2,
        lscMap = lscMap,
        lscRows = lscRows,
        lscCols = lscCols,
        targetLog = targetLog,
        lutPath = lutPath,
        exposure = exposure,
        contrast = contrast,
        saturation = saturation,
        outBitmap = outBitmap,
        gradingParams = gradingParams,
        filmParams = filmParams
    )

    external fun nativeCreateGLRenderer(): Long
    external fun nativeSetGLSurface(rendererHandle: Long, surface: android.view.Surface?)
    external fun nativeRenderGLFrame(
        rendererHandle: Long,
        bayerBuffer: ByteBuffer,
        width: Int,
        height: Int,
        orientation: Int = 0,
        cfaPattern: Int,
        whiteLevel: Int,
        blackLevels: FloatArray?,
        neutralPoint: FloatArray?,
        forwardMatrix1: FloatArray?,
        forwardMatrix2: FloatArray?,
        colorMatrix1: FloatArray? = null,
        colorMatrix2: FloatArray? = null,
        calibIllum1: Int = 21,
        calibIllum2: Int = 17,
        lscMap: FloatArray? = null,
        lscRows: Int = 0,
        lscCols: Int = 0,
        targetLog: Int = -1,
        lutPath: String? = null,
        exposure: Float = 0.0f,
        contrast: Float = 0.0f,
        saturation: Float = 0.0f,
        ptsNs: Long = -1L,
        gradingParams: FloatArray? = null,
        filmParams: FloatArray? = null
    ): Boolean
    external fun nativeDestroyGLRenderer(rendererHandle: Long)

    external fun nativeUpdateHeaderMetadata(
        fd: Int,
        activeLog: String?,
        activeLut: String?,
        exposure: Float,
        contrast: Float,
        saturation: Float,
        gradingMetadata: FloatArray? = null
    ): Boolean

    external fun nativeProcessRawMotionBayer(
        srcBuffer: ByteBuffer,
        srcWidth: Int,
        srcHeight: Int,
        srcRowStride: Int,
        dstBuffer: ByteBuffer,
        qualityMode: Int
    ): Int

    external fun nativeSubsampleBayer4x4(
        srcBuffer: ByteBuffer,
        srcWidth: Int,
        srcHeight: Int,
        srcRowStride: Int,
        dstBuffer: ByteBuffer
    ): Int

    external fun nativeComputeAdaptiveColorMatrix(
        neutralPoint: FloatArray,
        forwardMatrix1: FloatArray?,
        forwardMatrix2: FloatArray?,
        calibIllum1: Int,
        calibIllum2: Int,
        outColMajor: FloatArray
    ): Boolean

    fun extractFrameNeutralPoint(meta: LongArray, fallback: FloatArray): FloatArray {
        if (meta.size >= 8) {
            val r = java.lang.Float.intBitsToFloat(meta[5].toInt())
            val g = java.lang.Float.intBitsToFloat(meta[6].toInt())
            val b = java.lang.Float.intBitsToFloat(meta[7].toInt())
            if (r.isFinite() && g.isFinite() && b.isFinite() && r > 0.01f && g > 0.01f && b > 0.01f) {
                return floatArrayOf(r, g, b)
            }
        }
        return fallback
    }

    fun readHeader(handle: Long): Header? {
        val intParams = IntArray(19)
        val floatParams = FloatArray(58)
        val stringParams = arrayOfNulls<String>(4)

        if (!nativeGetHeader(handle, intParams, floatParams, stringParams)) {
            return null
        }

        val blackLevel = floatParams.copyOfRange(1, 5)
        val neutralPoint = floatParams.copyOfRange(5, 8)
        val baselineExposure = floatParams[8]
        val colorMatrix1 = floatParams.copyOfRange(9, 18)
        val colorMatrix2 = floatParams.copyOfRange(18, 27)
        val forwardMatrix1 = floatParams.copyOfRange(27, 36)
        val forwardMatrix2 = floatParams.copyOfRange(36, 45)
        val exposure = floatParams[45]
        val contrast = floatParams[46]
        val saturation = floatParams[47]
        val lscRows = intParams[12]
        val lscCols = intParams[13]
        val lscMap = if (lscRows >= 2 && lscCols >= 2) nativeGetLensShadingMap(handle) else null
        val gradingFlags = intParams[14]
        val colorEngineMode = intParams[15]
        val filmStock = intParams[16]
        val filmViewMode = intParams[17]
        val wbMode = intParams[18]
        val filmExposureEv = floatParams[48]
        val filmGrainScale = floatParams[49]
        val filmHalationScale = floatParams[50]
        val highlights = floatParams[51]
        val shadows = floatParams[52]
        val whites = floatParams[53]
        val blacks = floatParams[54]
        val wbTempOffset = floatParams[55]
        val wbTintOffset = floatParams[56]
        val wbManualTempK = if (floatParams[57] > 100f) floatParams[57] else 5500f

        return Header(
            width = intParams[0],
            height = intParams[1],
            bitDepth = intParams[2],
            cfaPattern = intParams[3],
            fps = floatParams[0],
            compressionType = intParams[4],
            audioSampleRate = intParams[5],
            audioChannels = intParams[6],
            whiteLevel = intParams[7],
            blackLevel = blackLevel,
            neutralPoint = neutralPoint,
            activeLutName = stringParams[0] ?: "",
            activeLogName = stringParams[1] ?: "",
            frameCount = intParams[8],
            orientation = intParams[9],
            calibrationIlluminant1 = intParams[10],
            calibrationIlluminant2 = intParams[11],
            baselineExposure = baselineExposure,
            exposure = exposure,
            contrast = contrast,
            saturation = saturation,
            colorMatrix1 = colorMatrix1,
            colorMatrix2 = colorMatrix2,
            forwardMatrix1 = forwardMatrix1,
            forwardMatrix2 = forwardMatrix2,
            make = stringParams[2] ?: "",
            model = stringParams[3] ?: "",
            lscMap = lscMap,
            lscRows = lscRows,
            lscCols = lscCols,
            gradingFlags = gradingFlags,
            colorEngineMode = colorEngineMode,
            filmStock = filmStock,
            filmViewMode = filmViewMode,
            filmExposureEv = filmExposureEv,
            filmGrainScale = filmGrainScale,
            filmHalationScale = filmHalationScale,
            highlights = highlights,
            shadows = shadows,
            whites = whites,
            blacks = blacks,
            wbMode = wbMode,
            wbTempOffset = wbTempOffset,
            wbTintOffset = wbTintOffset,
            wbManualTempK = wbManualTempK
        )
    }
}
