package top.maary.darkbag.pipeline.model

import androidx.annotation.StringRes
import top.maary.darkbag.R

/**
 * Physical specification for a Darkbag Darkroom Print Style.
 */
data class DigitalPrintItem(
    val id: String,
    val wireIndex: Int,
    @StringRes val nameResId: Int,
    val gammaPrint: Float,
    val mPrintRowMajor: FloatArray,
    val defaultPrinterLights: FloatArray,
    val densityOffset: Float,
    val blackLift: Float,
    val shoulderSoftness: Float,
    val shadowTint: FloatArray,
    val highlightTint: FloatArray
)

/**
 * Central catalog of Darkbag's 3 original Darkroom Print Styles.
 */
object DigitalPrintCatalog {

    const val ID_BALANCED = "balanced"
    const val ID_CRISP = "crisp"
    const val ID_DEEP_PRINT = "deep_print"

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

    private val builtIns: List<DigitalPrintItem> = listOf(
        DigitalPrintItem(
            id = ID_BALANCED,
            wireIndex = 0,
            nameResId = R.string.digital_film_print_balanced,
            gammaPrint = 1.72f,
            mPrintRowMajor = rowNorm3x3(
                1.04f, -0.02f, -0.02f,
                -0.02f, 1.04f, -0.02f,
                -0.01f, -0.02f, 1.03f
            ),
            defaultPrinterLights = floatArrayOf(0.0f, 0.0f, 0.0f),
            densityOffset = 0.0f,
            blackLift = 0.0f,
            shoulderSoftness = 0.55f,
            shadowTint = floatArrayOf(0.0f, 0.0f, 0.0f),
            highlightTint = floatArrayOf(0.004f, 0.002f, -0.004f)
        ),
        DigitalPrintItem(
            id = ID_CRISP,
            wireIndex = 1,
            nameResId = R.string.digital_film_print_crisp,
            gammaPrint = 1.84f,
            mPrintRowMajor = rowNorm3x3(
                1.07f, -0.04f, -0.03f,
                -0.03f, 1.06f, -0.03f,
                -0.02f, -0.03f, 1.05f
            ),
            defaultPrinterLights = floatArrayOf(0.008f, 0.004f, -0.006f),
            densityOffset = 0.0f,
            blackLift = 0.001f,
            shoulderSoftness = 0.52f,
            shadowTint = floatArrayOf(-0.006f, 0.008f, 0.004f),
            highlightTint = floatArrayOf(0.008f, 0.002f, -0.008f)
        ),
        DigitalPrintItem(
            id = ID_DEEP_PRINT,
            wireIndex = 2,
            nameResId = R.string.digital_film_print_deep_print,
            gammaPrint = 2.02f,
            mPrintRowMajor = rowNorm3x3(
                1.10f, -0.06f, -0.04f,
                -0.04f, 1.08f, -0.04f,
                -0.03f, -0.04f, 1.07f
            ),
            defaultPrinterLights = floatArrayOf(0.012f, 0.002f, -0.010f),
            densityOffset = -0.01f,
            blackLift = 0.0f,
            shoulderSoftness = 0.48f,
            shadowTint = floatArrayOf(0.003f, -0.002f, -0.004f),
            highlightTint = floatArrayOf(0.010f, 0.004f, -0.008f)
        )
    )

    fun builtInPrintStyles(): List<DigitalPrintItem> = builtIns

    fun findById(id: String?): DigitalPrintItem =
        builtIns.firstOrNull { it.id == id } ?: builtIns.first()

    fun findByWireIndex(index: Int): DigitalPrintItem =
        builtIns.firstOrNull { it.wireIndex == index } ?: builtIns.first()
}
