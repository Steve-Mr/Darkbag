package top.maary.darkbag.rawvideo

import android.content.Context
import android.graphics.Bitmap
import top.maary.darkbag.models.ColorLook
import top.maary.darkbag.models.EditConfig
import top.maary.darkbag.models.toColorLook
import top.maary.darkbag.models.withColorLook
import java.nio.ByteBuffer

// RAWVID has two fixed-length strings and no engine field. Never expose this token as a Log curve.
private const val EVERYDAY_HEADER = "builtin:5"

fun rawVideoLook(log: String?, lut: String?): ColorLook {
    val legacy = ColorLook.fromLegacy(log.takeUnless { it == EVERYDAY_HEADER }, lut, standardEngineMode = 0)
    return if (log == EVERYDAY_HEADER && legacy !is ColorLook.LogLut) ColorLook.Everyday else legacy
}

internal fun ColorLook.toRawVideoHeader(): Pair<String, String> {
    require(this !is ColorLook.ModernFilm) { "RAWVID does not support film recipes" }
    if (this == ColorLook.Everyday) return EVERYDAY_HEADER to ""
    val (log, lut) = toLegacyLogAndLut()
    // JNI treats null as “leave unchanged”; clearing a previous LUT requires an empty string.
    return log to lut.orEmpty()
}

internal fun RawVideoNative.Header.toRawVideoEditConfig(): EditConfig = EditConfig(
    exposure = exposure,
    contrast = contrast,
    saturation = saturation,
    colorEngineMode = 0 // Older RAWVID files used the original EditConfig default, not today's camera look.
).withColorLook(rawVideoLook(activeLogName, activeLutName))

/** Shared CPU first-frame path for thumbnails and companion JPEGs. The caller owns the reader. */
internal fun RawVideoNative.Header.renderFirstFrame(
    context: Context,
    handle: Long,
    thumbnailWidth: Int? = null,
    config: EditConfig = toRawVideoEditConfig()
): Bitmap? {
    if (width <= 0 || height <= 0 || width > Int.MAX_VALUE / 2 / height) return null
    val buffer = ByteBuffer.allocateDirect(width * height * 2)
    val meta = LongArray(8)
    if (RawVideoNative.nativeReadFrame(handle, 0, meta, buffer) <= 0) return null

    val native = config.toColorLook().toNativeParams(context, fallbackStandardEngine = config.colorEngineMode)
    val frameWidth = thumbnailWidth ?: width
    val frameHeight = (frameWidth.toLong() * height / width).toInt().coerceAtLeast(1)
    val swap = orientation == 90 || orientation == 270
    val bitmap = Bitmap.createBitmap(
        if (swap) frameHeight else frameWidth,
        if (swap) frameWidth else frameHeight,
        Bitmap.Config.ARGB_8888
    )
    val rendered = RawVideoNative.nativeDebayerFrameToBitmap(
        bayerBuffer = buffer,
        width = width,
        height = height,
        orientation = orientation,
        cfaPattern = cfaPattern,
        whiteLevel = whiteLevel,
        blackLevel = blackLevel.firstOrNull() ?: 64f,
        blackLevels = blackLevel,
        neutralPoint = RawVideoNative.extractFrameNeutralPoint(meta, neutralPoint),
        forwardMatrix1 = forwardMatrix1,
        forwardMatrix2 = forwardMatrix2,
        colorMatrix1 = colorMatrix1,
        colorMatrix2 = colorMatrix2,
        calibIllum1 = calibrationIlluminant1,
        calibIllum2 = calibrationIlluminant2,
        lscMap = lscMap,
        lscRows = lscRows,
        lscCols = lscCols,
        targetLog = native.targetLogIndex.takeIf { it > 0 } ?: -1,
        lutPath = native.lutPath,
        exposure = config.exposure,
        contrast = config.contrast,
        saturation = config.saturation,
        outBitmap = bitmap
    )
    if (rendered) return bitmap
    bitmap.recycle()
    return null
}
