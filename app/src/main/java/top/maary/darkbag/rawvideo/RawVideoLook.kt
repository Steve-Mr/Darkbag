package top.maary.darkbag.rawvideo

import android.content.Context
import android.graphics.Bitmap
import top.maary.darkbag.models.ColorLook
import top.maary.darkbag.models.EditConfig
import top.maary.darkbag.models.FilmRecipe
import top.maary.darkbag.models.FilmStock
import top.maary.darkbag.models.FilmViewMode
import top.maary.darkbag.models.toColorLook
import top.maary.darkbag.models.withColorLook
import top.maary.darkbag.processor.ColorProcessor
import java.nio.ByteBuffer

// RAWVID has two fixed-length strings and no engine field in v1/v2. Never expose this token as a Log curve.
private const val EVERYDAY_HEADER = "builtin:5"

fun rawVideoLook(log: String?, lut: String?): ColorLook {
    val legacy = ColorLook.fromLegacy(log.takeUnless { it == EVERYDAY_HEADER }, lut, standardEngineMode = 0)
    return if (log == EVERYDAY_HEADER && legacy !is ColorLook.LogLut) ColorLook.Everyday else legacy
}

internal fun ColorLook.toRawVideoHeader(): Pair<String, String> {
    if (this == ColorLook.Everyday) return EVERYDAY_HEADER to ""
    val (log, lut) = toLegacyLogAndLut()
    // JNI treats null as “leave unchanged”; clearing a previous LUT requires an empty string.
    return log to lut.orEmpty()
}

/**
 * Packs EditConfig into the 18-float layout expected by nativeStartRecording / nativeUpdateHeaderMetadata:
 * [0] gradingFlags, [1] colorEngineMode, [2] filmStock, [3] filmViewMode,
 * [4] filmExposureEv, [5] filmGrainScale, [6] filmHalationScale,
 * [7] exposure, [8] contrast, [9] saturation,
 * [10] highlights, [11] shadows, [12] whites, [13] blacks,
 * [14] wbMode, [15] wbTempOffset, [16] wbTintOffset, [17] wbManualTempK
 */
internal fun EditConfig.toRawVideoHeaderGrading(): FloatArray {
    var flags = RawVideoNative.GRADING_FLAG_EXTENDED or
        RawVideoNative.GRADING_FLAG_COLOR_ENGINE or
        RawVideoNative.GRADING_FLAG_WB or
        RawVideoNative.GRADING_FLAG_HSWB
    val recipe = filmRecipe
    if (recipe != null || colorEngineMode == ColorProcessor.COLOR_ENGINE_C41_FILM) {
        flags = flags or RawVideoNative.GRADING_FLAG_FILM_RECIPE
    }
    val effectiveRecipe = recipe ?: FilmRecipe()
    return floatArrayOf(
        flags.toFloat(),
        colorEngineMode.toFloat(),
        effectiveRecipe.stock.index.toFloat(),
        effectiveRecipe.viewMode.index.toFloat(),
        effectiveRecipe.exposureEv.coerceIn(-3f, 3f),
        effectiveRecipe.grainScale.coerceIn(0f, 2f),
        effectiveRecipe.halationScale.coerceIn(0f, 2f),
        exposure,
        contrast,
        saturation,
        highlights,
        shadows,
        whites,
        blacks,
        wbMode.coerceIn(0, 2).toFloat(),
        wbTempOffset,
        wbTintOffset,
        if (wbManualTempK > 100f) wbManualTempK else 5500f
    )
}

/**
 * Packs render-time grading params (13 floats) expected by nativeRenderGLFrame / nativeDebayerFrameToBitmap:
 * [0] colorEngineMode, [1] tonePostLut, [2] exposure, [3] contrast, [4] saturation,
 * [5] highlights, [6] shadows, [7] whites, [8] blacks,
 * [9] wbMode, [10] wbTempOffset, [11] wbTintOffset, [12] wbManualTempK
 */
internal fun EditConfig.toRawVideoRenderGrading(
    colorEngineMode: Int = this.colorEngineMode,
    tonePostLut: Boolean = false
): FloatArray = floatArrayOf(
    colorEngineMode.toFloat(),
    if (tonePostLut) 1f else 0f,
    exposure,
    contrast,
    saturation,
    highlights,
    shadows,
    whites,
    blacks,
    wbMode.coerceIn(0, 2).toFloat(),
    wbTempOffset,
    wbTintOffset,
    if (wbManualTempK > 100f) wbManualTempK else 5500f
)

internal fun RawVideoNative.Header.toRawVideoEditConfig(): EditConfig {
    val hasExtended = (gradingFlags and RawVideoNative.GRADING_FLAG_EXTENDED) != 0
    if (!hasExtended) {
        return EditConfig(
            exposure = exposure,
            contrast = contrast,
            saturation = saturation,
            colorEngineMode = 0 // Older RAWVID files used the original EditConfig default, not today's camera look.
        ).withColorLook(rawVideoLook(activeLogName, activeLutName))
    }

    val hasEngine = (gradingFlags and RawVideoNative.GRADING_FLAG_COLOR_ENGINE) != 0
    val hasFilm = (gradingFlags and RawVideoNative.GRADING_FLAG_FILM_RECIPE) != 0
    val hasHswb = (gradingFlags and RawVideoNative.GRADING_FLAG_HSWB) != 0
    val hasWb = (gradingFlags and RawVideoNative.GRADING_FLAG_WB) != 0

    val resolvedEngine = if (hasEngine) colorEngineMode else 0
    val recipe = if (hasFilm || resolvedEngine == ColorProcessor.COLOR_ENGINE_C41_FILM) {
        FilmRecipe(
            stock = FilmStock.fromIndex(filmStock),
            viewMode = FilmViewMode.fromIndex(filmViewMode),
            grainScale = filmGrainScale.coerceIn(0f, 2f),
            halationScale = filmHalationScale.coerceIn(0f, 2f),
            exposureEv = filmExposureEv.coerceIn(-3f, 3f)
        )
    } else null

    val logActive = activeLogName.isNotBlank() &&
        !activeLogName.equals("None", ignoreCase = true) &&
        activeLogName != EVERYDAY_HEADER
    val cleanLut = activeLutName.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) }

    val look = when {
        logActive || cleanLut != null -> ColorLook.LogLut(
            logCurve = if (logActive) activeLogName else "None",
            lutFileName = cleanLut
        )
        activeLogName == EVERYDAY_HEADER || resolvedEngine == ColorLook.Everyday.ID -> ColorLook.Everyday
        resolvedEngine == ColorProcessor.COLOR_ENGINE_C41_FILM -> ColorLook.ModernFilm(recipe ?: FilmRecipe())
        else -> ColorLook.Standard(engineMode = resolvedEngine.takeIf { it in 0..3 } ?: 0)
    }

    return EditConfig(
        exposure = exposure,
        contrast = contrast,
        saturation = saturation,
        highlights = if (hasHswb) highlights else 0f,
        shadows = if (hasHswb) shadows else 0f,
        whites = if (hasHswb) whites else 0f,
        blacks = if (hasHswb) blacks else 0f,
        wbMode = if (hasWb) wbMode.coerceIn(0, 2) else 0,
        wbTempOffset = if (hasWb) wbTempOffset else 0f,
        wbTintOffset = if (hasWb) wbTintOffset else 0f,
        wbManualTempK = if (hasWb && wbManualTempK > 100f) wbManualTempK else 5500f,
        colorEngineMode = resolvedEngine,
        filmRecipe = recipe
    ).withColorLook(look)
}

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

    val look = config.toColorLook()
    val native = look.toNativeParams(context, fallbackStandardEngine = config.colorEngineMode)
    val targetLog = when (look) {
        is ColorLook.ModernFilm -> 3
        ColorLook.Everyday, is ColorLook.LogLut -> native.targetLogIndex.takeIf { it > 0 } ?: -1
        is ColorLook.Standard -> -1
    }
    val tonePostLut = look is ColorLook.ModernFilm
    val gradingParams = config.toRawVideoRenderGrading(
        colorEngineMode = native.colorEngineMode,
        tonePostLut = tonePostLut
    )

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
        targetLog = targetLog,
        lutPath = native.lutPath,
        exposure = config.exposure,
        contrast = config.contrast,
        saturation = config.saturation,
        outBitmap = bitmap,
        gradingParams = gradingParams,
        filmParams = native.filmParams
    )
    if (rendered) return bitmap
    bitmap.recycle()
    return null
}
