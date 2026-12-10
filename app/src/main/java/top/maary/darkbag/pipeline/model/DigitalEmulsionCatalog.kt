package top.maary.darkbag.pipeline.model

import androidx.annotation.StringRes
import top.maary.darkbag.R

/**
 * Physical specification for an original Darkbag Digital Emulsion.
 * Matrix fields are row-major and normalized to preserve neutral grays.
 */
data class DigitalEmulsionItem(
    val id: String,
    val wireIndex: Int,
    @StringRes val nameResId: Int,
    @StringRes val descResId: Int,
    val defaultPrintStyleId: String,
    val defaultOptics: LensOpticsParams,
    val mono: Boolean,
    val baseRatingEv: Float,
    val mSensRowMajor: FloatArray,
    val evShift: FloatArray,
    val dMin: FloatArray,
    val dMax: FloatArray,
    val gamma: FloatArray,
    val e0: FloatArray,
    val nu: FloatArray,
    val mDirRowMajor: FloatArray,
    val dMask: FloatArray,
    val maskConsume: Float,
    val dyeCrossRowMajor: FloatArray,
    val baseGrain: Float
) {
    fun toRecipe(): DigitalFilmRecipe = DigitalFilmRecipe(
        schemaVersion = DigitalFilmRecipe.SCHEMA_VERSION_V2,
        emulsionId = id,
        printStyleId = defaultPrintStyleId,
        emulsionOverrides = EmulsionOverrides(),
        printAdjustments = PrintAdjustments(),
        optics = defaultOptics
    )
}

/**
 * Central catalog of Darkbag's 6 original Digital Emulsions.
 */
object DigitalEmulsionCatalog {

    const val ID_DEFAULT = "default"
    const val ID_NEUTRAL = "neutral"
    const val ID_AIR = "air"
    const val ID_AMBER = "amber"
    const val ID_NOCTURNE = "nocturne"
    const val ID_SILVER_MONO = "silver_mono"

    private fun rowNorm3x3(
        r0: Float, r1: Float, r2: Float,
        g0: Float, g1: Float, g2: Float,
        b0: Float, b1: Float, b2: Float
    ): FloatArray {
        val sr = r0 + r1 + r2
        val sg = g0 + g1 + g2
        val sb = b0 + b1 + b2
        return floatArrayOf(
            r0 / sr, r1 / sr, r2 / sr,
            g0 / sg, g1 / sg, g2 / sg,
            b0 / sb, b1 / sb, b2 / sb
        )
    }

    private val builtIns: List<DigitalEmulsionItem> = listOf(
        DigitalEmulsionItem(
            id = ID_DEFAULT,
            wireIndex = 0,
            nameResId = R.string.digital_film_style_default,
            descResId = R.string.digital_film_style_default_desc,
            defaultPrintStyleId = DigitalPrintCatalog.ID_BALANCED,
            defaultOptics = LensOpticsParams(caStrength = 0.22f, edgeSoftness = 0.18f, vignette = 0.25f, glow = 0.18f, halation = 0.14f),
            mono = false,
            baseRatingEv = 0.00f,
            mSensRowMajor = rowNorm3x3(
                0.92f, 0.06f, 0.02f,
                0.04f, 0.90f, 0.06f,
                0.01f, 0.08f, 0.91f
            ),
            evShift = floatArrayOf(0.00f, 0.00f, 0.00f),
            dMin = floatArrayOf(0.08f, 0.08f, 0.08f),
            dMax = floatArrayOf(2.25f, 2.30f, 2.38f),
            gamma = floatArrayOf(0.56f, 0.58f, 0.60f),
            e0 = floatArrayOf(0.00f, 0.00f, 0.01f),
            nu = floatArrayOf(1.05f, 1.02f, 0.98f),
            mDirRowMajor = rowNorm3x3(
                1.10f, -0.06f, -0.04f,
                -0.05f, 1.11f, -0.06f,
                -0.03f, -0.06f, 1.09f
            ),
            dMask = floatArrayOf(0.14f, 0.56f, 0.98f),
            maskConsume = 0.25f,
            dyeCrossRowMajor = rowNorm3x3(
                1.00f, 0.06f, 0.02f,
                0.05f, 1.00f, 0.08f,
                0.02f, 0.07f, 1.00f
            ),
            baseGrain = 0.26f
        ),
        DigitalEmulsionItem(
            id = ID_NEUTRAL,
            wireIndex = 1,
            nameResId = R.string.digital_film_style_neutral,
            descResId = R.string.digital_film_style_neutral_desc,
            defaultPrintStyleId = DigitalPrintCatalog.ID_BALANCED,
            defaultOptics = LensOpticsParams(caStrength = 0.10f, edgeSoftness = 0.08f, vignette = 0.12f, glow = 0.08f, halation = 0.04f),
            mono = false,
            baseRatingEv = 0.00f,
            mSensRowMajor = rowNorm3x3(
                0.96f, 0.03f, 0.01f,
                0.02f, 0.96f, 0.02f,
                0.01f, 0.03f, 0.96f
            ),
            evShift = floatArrayOf(0.00f, 0.00f, 0.00f),
            dMin = floatArrayOf(0.08f, 0.08f, 0.08f),
            dMax = floatArrayOf(2.35f, 2.35f, 2.35f),
            gamma = floatArrayOf(0.52f, 0.52f, 0.52f),
            e0 = floatArrayOf(0.00f, 0.00f, 0.00f),
            nu = floatArrayOf(1.00f, 1.00f, 1.00f),
            mDirRowMajor = rowNorm3x3(
                1.04f, -0.02f, -0.02f,
                -0.02f, 1.04f, -0.02f,
                -0.02f, -0.02f, 1.04f
            ),
            dMask = floatArrayOf(0.12f, 0.50f, 0.90f),
            maskConsume = 0.22f,
            dyeCrossRowMajor = rowNorm3x3(
                1.00f, 0.03f, 0.01f,
                0.03f, 1.00f, 0.04f,
                0.01f, 0.04f, 1.00f
            ),
            baseGrain = 0.16f
        ),
        DigitalEmulsionItem(
            id = ID_AIR,
            wireIndex = 2,
            nameResId = R.string.digital_film_style_air,
            descResId = R.string.digital_film_style_air_desc,
            defaultPrintStyleId = DigitalPrintCatalog.ID_CRISP,
            defaultOptics = LensOpticsParams(caStrength = 0.18f, edgeSoftness = 0.22f, vignette = 0.15f, glow = 0.42f, halation = 0.10f),
            mono = false,
            baseRatingEv = 0.70f,
            mSensRowMajor = rowNorm3x3(
                0.91f, 0.07f, 0.02f,
                0.04f, 0.90f, 0.06f,
                0.01f, 0.07f, 0.92f
            ),
            evShift = floatArrayOf(0.005f, 0.000f, -0.005f),
            dMin = floatArrayOf(0.08f, 0.08f, 0.08f),
            dMax = floatArrayOf(2.24f, 2.28f, 2.34f),
            gamma = floatArrayOf(0.52f, 0.54f, 0.56f),
            e0 = floatArrayOf(-0.02f, 0.00f, 0.02f),
            nu = floatArrayOf(0.95f, 0.94f, 0.92f),
            mDirRowMajor = rowNorm3x3(
                1.08f, -0.05f, -0.03f,
                -0.04f, 1.08f, -0.04f,
                -0.02f, -0.05f, 1.07f
            ),
            dMask = floatArrayOf(0.13f, 0.54f, 0.95f),
            maskConsume = 0.24f,
            dyeCrossRowMajor = rowNorm3x3(
                1.00f, 0.05f, 0.02f,
                0.04f, 1.00f, 0.06f,
                0.02f, 0.06f, 1.00f
            ),
            baseGrain = 0.20f
        ),
        DigitalEmulsionItem(
            id = ID_AMBER,
            wireIndex = 3,
            nameResId = R.string.digital_film_style_amber,
            descResId = R.string.digital_film_style_amber_desc,
            defaultPrintStyleId = DigitalPrintCatalog.ID_CRISP,
            defaultOptics = LensOpticsParams(caStrength = 0.28f, edgeSoftness = 0.24f, vignette = 0.30f, glow = 0.20f, halation = 0.18f),
            mono = false,
            baseRatingEv = 0.00f,
            mSensRowMajor = rowNorm3x3(
                0.95f, 0.05f, 0.00f,
                0.05f, 0.89f, 0.06f,
                0.00f, 0.09f, 0.91f
            ),
            evShift = floatArrayOf(0.028f, 0.008f, -0.028f),
            dMin = floatArrayOf(0.09f, 0.08f, 0.10f),
            dMax = floatArrayOf(2.35f, 2.38f, 2.42f),
            gamma = floatArrayOf(0.62f, 0.64f, 0.65f),
            e0 = floatArrayOf(-0.02f, 0.00f, 0.03f),
            nu = floatArrayOf(1.15f, 1.10f, 1.02f),
            mDirRowMajor = rowNorm3x3(
                1.14f, -0.08f, -0.06f,
                -0.06f, 1.13f, -0.07f,
                -0.04f, -0.07f, 1.11f
            ),
            dMask = floatArrayOf(0.15f, 0.58f, 1.02f),
            maskConsume = 0.28f,
            dyeCrossRowMajor = rowNorm3x3(
                1.00f, 0.07f, 0.02f,
                0.05f, 1.00f, 0.09f,
                0.02f, 0.08f, 1.00f
            ),
            baseGrain = 0.34f
        ),
        DigitalEmulsionItem(
            id = ID_NOCTURNE,
            wireIndex = 4,
            nameResId = R.string.digital_film_style_nocturne,
            descResId = R.string.digital_film_style_nocturne_desc,
            defaultPrintStyleId = DigitalPrintCatalog.ID_BALANCED,
            defaultOptics = LensOpticsParams(caStrength = 0.26f, edgeSoftness = 0.22f, vignette = 0.32f, glow = 0.28f, halation = 0.68f),
            mono = false,
            baseRatingEv = 0.00f,
            mSensRowMajor = rowNorm3x3(
                0.88f, 0.09f, 0.03f,
                0.03f, 0.89f, 0.08f,
                0.01f, 0.07f, 0.92f
            ),
            evShift = floatArrayOf(-0.035f, 0.000f, 0.045f),
            dMin = floatArrayOf(0.08f, 0.08f, 0.09f),
            dMax = floatArrayOf(2.28f, 2.32f, 2.36f),
            gamma = floatArrayOf(0.58f, 0.60f, 0.62f),
            e0 = floatArrayOf(0.01f, 0.00f, -0.02f),
            nu = floatArrayOf(1.08f, 1.04f, 0.96f),
            mDirRowMajor = rowNorm3x3(
                1.12f, -0.07f, -0.05f,
                -0.05f, 1.12f, -0.07f,
                -0.04f, -0.06f, 1.10f
            ),
            dMask = floatArrayOf(0.13f, 0.52f, 0.94f),
            maskConsume = 0.25f,
            dyeCrossRowMajor = rowNorm3x3(
                1.00f, 0.05f, 0.02f,
                0.04f, 1.00f, 0.08f,
                0.02f, 0.06f, 1.00f
            ),
            baseGrain = 0.42f
        ),
        DigitalEmulsionItem(
            id = ID_SILVER_MONO,
            wireIndex = 5,
            nameResId = R.string.digital_film_style_silver_mono,
            descResId = R.string.digital_film_style_silver_mono_desc,
            defaultPrintStyleId = DigitalPrintCatalog.ID_DEEP_PRINT,
            defaultOptics = LensOpticsParams(caStrength = 0.20f, edgeSoftness = 0.22f, vignette = 0.34f, glow = 0.22f, halation = 0.00f),
            mono = true,
            baseRatingEv = 0.00f,
            mSensRowMajor = rowNorm3x3(
                0.30f, 0.58f, 0.12f,
                0.30f, 0.58f, 0.12f,
                0.30f, 0.58f, 0.12f
            ),
            evShift = floatArrayOf(0.00f, 0.00f, 0.00f),
            dMin = floatArrayOf(0.10f, 0.10f, 0.10f),
            dMax = floatArrayOf(2.40f, 2.40f, 2.40f),
            gamma = floatArrayOf(0.66f, 0.66f, 0.66f),
            e0 = floatArrayOf(0.00f, 0.00f, 0.00f),
            nu = floatArrayOf(1.15f, 1.15f, 1.15f),
            mDirRowMajor = floatArrayOf(
                1.0f, 0.0f, 0.0f,
                0.0f, 1.0f, 0.0f,
                0.0f, 0.0f, 1.0f
            ),
            dMask = floatArrayOf(0.06f, 0.06f, 0.06f),
            maskConsume = 0.00f,
            dyeCrossRowMajor = floatArrayOf(
                1.0f, 0.0f, 0.0f,
                0.0f, 1.0f, 0.0f,
                0.0f, 0.0f, 1.0f
            ),
            baseGrain = 0.48f
        )
    )

    fun builtInEmulsions(): List<DigitalEmulsionItem> = builtIns

    fun findById(id: String?): DigitalEmulsionItem =
        builtIns.firstOrNull { it.id == id } ?: builtIns.first()

    fun findByWireIndex(index: Int): DigitalEmulsionItem =
        builtIns.firstOrNull { it.wireIndex == index } ?: builtIns.first()
}
