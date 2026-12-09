package top.maary.darkbag.pipeline.model

import android.os.Parcelable
import kotlinx.parcelize.Parcelize
import org.json.JSONObject

/**
 * Pure-domain, Playground-independent Digital Film physical recipe descriptor.
 * Shared across capture recipes, per-image non-destructive edits (EditConfig),
 * and future standalone Recipe Editor workflows.
 */
@Parcelize
data class DigitalFilmParams(
    val presetId: String = PRESET_DEFAULT,
    val density: Float = 0.42f,
    val separation: Float = 0.34f,
    val contrast: Float = 0.16f,
    val toe: Float = 0.35f,
    val shoulder: Float = 0.50f,
    val glow: Float = 0.16f,
    val halation: Float = 0.05f,
    val grain: Float = 0.10f,
    val shadowBalance: Float = 0.0f,
    val highlightBalance: Float = 0.0f,
    val mono: Boolean = false,
    val monoWeightR: Float = 0.34f,
    val monoWeightG: Float = 0.54f,
    val monoWeightB: Float = 0.12f
) : Parcelable {

    fun clamped(): DigitalFilmParams = copy(
        density = density.coerceIn(0.0f, 1.0f),
        separation = separation.coerceIn(0.0f, 1.0f),
        contrast = contrast.coerceIn(-0.5f, 1.0f),
        toe = toe.coerceIn(0.0f, 1.0f),
        shoulder = shoulder.coerceIn(0.0f, 1.0f),
        glow = glow.coerceIn(0.0f, 1.0f),
        halation = halation.coerceIn(0.0f, 1.0f),
        grain = grain.coerceIn(0.0f, 1.0f),
        shadowBalance = shadowBalance.coerceIn(-1.0f, 1.0f),
        highlightBalance = highlightBalance.coerceIn(-1.0f, 1.0f),
        monoWeightR = monoWeightR.coerceIn(0.0f, 1.0f),
        monoWeightG = monoWeightG.coerceIn(0.0f, 1.0f),
        monoWeightB = monoWeightB.coerceIn(0.0f, 1.0f)
    )

    fun toFloatArray(): FloatArray = floatArrayOf(
        density,
        separation,
        contrast,
        toe,
        shoulder,
        glow,
        halation,
        grain,
        shadowBalance,
        highlightBalance,
        if (mono) 1.0f else 0.0f,
        monoWeightR,
        monoWeightG,
        monoWeightB
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("preset_id", presetId)
        put("density", density.toDouble())
        put("separation", separation.toDouble())
        put("contrast", contrast.toDouble())
        put("toe", toe.toDouble())
        put("shoulder", shoulder.toDouble())
        put("glow", glow.toDouble())
        put("halation", halation.toDouble())
        put("grain", grain.toDouble())
        put("shadow_balance", shadowBalance.toDouble())
        put("highlight_balance", highlightBalance.toDouble())
        put("mono", mono)
        put("mono_weight_r", monoWeightR.toDouble())
        put("mono_weight_g", monoWeightG.toDouble())
        put("mono_weight_b", monoWeightB.toDouble())
    }

    companion object {
        const val PRESET_DEFAULT = "default"
        const val PRESET_NEUTRAL = "neutral"
        const val PRESET_AIR = "air"
        const val PRESET_NOCTURNE = "nocturne"
        const val PRESET_SILVER_MONO = "silver_mono"
        const val PRESET_NEUTRAL_LUT_BASE = "neutral_lut_base"
        const val FLOAT_ARRAY_SIZE = 14

        val DEFAULT = DigitalFilmParams()

        val NEUTRAL = DigitalFilmParams(
            presetId = PRESET_NEUTRAL,
            density = 0.12f,
            separation = 0.10f,
            contrast = 0.00f,
            toe = 0.15f,
            shoulder = 0.62f,
            glow = 0.05f,
            halation = 0.00f,
            grain = 0.06f
        )

        val AIR = DigitalFilmParams(
            presetId = PRESET_AIR,
            density = 0.18f,
            separation = 0.20f,
            contrast = -0.10f,
            toe = 0.08f,
            shoulder = 0.72f,
            glow = 0.52f,
            halation = 0.08f,
            grain = 0.14f,
            shadowBalance = 0.06f,
            highlightBalance = 0.16f
        )

        val NOCTURNE = DigitalFilmParams(
            presetId = PRESET_NOCTURNE,
            density = 0.58f,
            separation = 0.45f,
            contrast = 0.25f,
            toe = 0.55f,
            shoulder = 0.60f,
            glow = 0.35f,
            halation = 0.55f,
            grain = 0.24f,
            shadowBalance = -0.22f,
            highlightBalance = 0.20f
        )

        val SILVER_MONO = DigitalFilmParams(
            presetId = PRESET_SILVER_MONO,
            density = 0.0f,
            separation = 0.0f,
            contrast = 0.30f,
            toe = 0.48f,
            shoulder = 0.55f,
            glow = 0.22f,
            halation = 0.0f,
            grain = 0.36f,
            shadowBalance = -0.05f,
            highlightBalance = 0.04f,
            mono = true,
            monoWeightR = 0.34f,
            monoWeightG = 0.54f,
            monoWeightB = 0.12f
        )

        fun resolveNativeColorEngineMode(enableLutOpticalFinish: Boolean): Int =
            if (enableLutOpticalFinish) 4 else 5

        val NEUTRAL_LUT_BASE = DigitalFilmParams(
            presetId = PRESET_NEUTRAL_LUT_BASE,
            density = 0.12f,
            separation = 0.10f,
            contrast = 0.0f,
            toe = 0.15f,
            shoulder = 0.62f,
            glow = 0.0f,
            halation = 0.0f,
            grain = 0.0f
        )

        fun fromFloatArray(
            arr: FloatArray?,
            presetId: String = PRESET_DEFAULT
        ): DigitalFilmParams {
            if (arr == null || arr.size < FLOAT_ARRAY_SIZE) return DEFAULT
            return DigitalFilmParams(
                presetId = presetId,
                density = arr[0],
                separation = arr[1],
                contrast = arr[2],
                toe = arr[3],
                shoulder = arr[4],
                glow = arr[5],
                halation = arr[6],
                grain = arr[7],
                shadowBalance = arr[8],
                highlightBalance = arr[9],
                mono = arr[10] >= 0.5f,
                monoWeightR = arr[11],
                monoWeightG = arr[12],
                monoWeightB = arr[13]
            ).clamped()
        }

        fun fromJson(obj: JSONObject?): DigitalFilmParams? {
            if (obj == null) return null
            return DigitalFilmParams(
                presetId = obj.optString("preset_id", PRESET_DEFAULT),
                density = obj.optDouble("density", DEFAULT.density.toDouble()).toFloat(),
                separation = obj.optDouble("separation", DEFAULT.separation.toDouble()).toFloat(),
                contrast = obj.optDouble("contrast", DEFAULT.contrast.toDouble()).toFloat(),
                toe = obj.optDouble("toe", DEFAULT.toe.toDouble()).toFloat(),
                shoulder = obj.optDouble("shoulder", DEFAULT.shoulder.toDouble()).toFloat(),
                glow = obj.optDouble("glow", DEFAULT.glow.toDouble()).toFloat(),
                halation = obj.optDouble("halation", DEFAULT.halation.toDouble()).toFloat(),
                grain = obj.optDouble("grain", DEFAULT.grain.toDouble()).toFloat(),
                shadowBalance = obj.optDouble("shadow_balance", 0.0).toFloat(),
                highlightBalance = obj.optDouble("highlight_balance", 0.0).toFloat(),
                mono = obj.optBoolean("mono", false),
                monoWeightR = obj.optDouble("mono_weight_r", DEFAULT.monoWeightR.toDouble()).toFloat(),
                monoWeightG = obj.optDouble("mono_weight_g", DEFAULT.monoWeightG.toDouble()).toFloat(),
                monoWeightB = obj.optDouble("mono_weight_b", DEFAULT.monoWeightB.toDouble()).toFloat()
            ).clamped()
        }
    }
}
