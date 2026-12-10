package top.maary.darkbag.pipeline.model

import android.os.Parcelable
import kotlinx.parcelize.Parcelize
import org.json.JSONObject

/**
 * Runtime inspection mode for Darkroom viewing (never persisted as camera capture default).
 */
enum class DigitalFilmViewMode(val wireIndex: Int) {
    POSITIVE(0),
    NEGATIVE(1),
    SPLIT_CURTAIN(2);

    companion object {
        fun fromWireIndex(index: Int): DigitalFilmViewMode =
            entries.firstOrNull { it.wireIndex == index } ?: POSITIVE
    }
}

/**
 * User-tunable emulsion development & exposure overrides.
 */
@Parcelize
data class EmulsionOverrides(
    val exposureRatingEv: Float = 0.0f,
    val developmentPush: Float = 0.0f,
    val grainScale: Float = 1.0f
) : Parcelable {
    fun clamped(): EmulsionOverrides = copy(
        exposureRatingEv = exposureRatingEv.coerceIn(-1.0f, 2.0f),
        developmentPush = developmentPush.coerceIn(-1.0f, 2.0f),
        grainScale = grainScale.coerceIn(0.0f, 2.0f)
    )
}

/**
 * User-tunable darkroom print & color-head adjustments.
 */
@Parcelize
data class PrintAdjustments(
    val autoMetering: Boolean = true,
    val densityOffset: Float = 0.0f,
    val printerLightR: Float = 0.0f,
    val printerLightG: Float = 0.0f,
    val printerLightB: Float = 0.0f,
    val contrastOffset: Float = 0.0f
) : Parcelable {
    fun clamped(): PrintAdjustments = copy(
        densityOffset = densityOffset.coerceIn(-0.35f, 0.35f),
        printerLightR = printerLightR.coerceIn(-0.20f, 0.20f),
        printerLightG = printerLightG.coerceIn(-0.20f, 0.20f),
        printerLightB = printerLightB.coerceIn(-0.20f, 0.20f),
        contrastOffset = contrastOffset.coerceIn(-0.30f, 0.30f)
    )
}

/**
 * Lens & optical finish parameters applied in linear radiance domain.
 */
@Parcelize
data class LensOpticsParams(
    val caStrength: Float = 0.22f,
    val edgeSoftness: Float = 0.18f,
    val vignette: Float = 0.25f,
    val glow: Float = 0.18f,
    val halation: Float = 0.14f
) : Parcelable {
    fun clamped(): LensOpticsParams = copy(
        caStrength = caStrength.coerceIn(0.0f, 1.0f),
        edgeSoftness = edgeSoftness.coerceIn(0.0f, 1.0f),
        vignette = vignette.coerceIn(0.0f, 1.0f),
        glow = glow.coerceIn(0.0f, 1.0f),
        halation = halation.coerceIn(0.0f, 1.0f)
    )
}

/**
 * Orthogonal 3-tier Digital Film recipe (v2):
 * Emulsion (Stock) x Print Style x Lens Optics.
 */
@Parcelize
data class DigitalFilmRecipe(
    val schemaVersion: Int = SCHEMA_VERSION_V2,
    val emulsionId: String = DigitalEmulsionCatalog.ID_DEFAULT,
    val printStyleId: String = DigitalPrintCatalog.ID_BALANCED,
    val emulsionOverrides: EmulsionOverrides = EmulsionOverrides(),
    val printAdjustments: PrintAdjustments = PrintAdjustments(),
    val optics: LensOpticsParams = DigitalEmulsionCatalog.findById(emulsionId).defaultOptics
) : Parcelable {

    fun clamped(): DigitalFilmRecipe {
        val resolvedStock = DigitalEmulsionCatalog.findById(emulsionId)
        val resolvedPrint = DigitalPrintCatalog.findById(printStyleId)
        return copy(
            schemaVersion = SCHEMA_VERSION_V2,
            emulsionId = resolvedStock.id,
            printStyleId = resolvedPrint.id,
            emulsionOverrides = emulsionOverrides.clamped(),
            printAdjustments = printAdjustments.clamped(),
            optics = optics.clamped()
        )
    }

    fun toNativeFloatArray(viewMode: DigitalFilmViewMode = DigitalFilmViewMode.POSITIVE): FloatArray {
        val c = clamped()
        val stockIdx = DigitalEmulsionCatalog.findById(c.emulsionId).wireIndex.toFloat()
        val printIdx = DigitalPrintCatalog.findById(c.printStyleId).wireIndex.toFloat()
        return floatArrayOf(
            SCHEMA_VERSION_V2.toFloat(),
            stockIdx,
            printIdx,
            viewMode.wireIndex.toFloat(),
            c.emulsionOverrides.exposureRatingEv,
            c.emulsionOverrides.developmentPush,
            c.emulsionOverrides.grainScale,
            if (c.printAdjustments.autoMetering) 1.0f else 0.0f,
            c.printAdjustments.densityOffset,
            c.printAdjustments.printerLightR,
            c.printAdjustments.printerLightG,
            c.printAdjustments.printerLightB,
            c.printAdjustments.contrastOffset,
            c.optics.caStrength,
            c.optics.edgeSoftness,
            c.optics.vignette,
            c.optics.glow,
            c.optics.halation
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        val c = clamped()
        put("schema_version", c.schemaVersion)
        put("emulsion_id", c.emulsionId)
        put("print_style_id", c.printStyleId)
        put("exposure_rating_ev", c.emulsionOverrides.exposureRatingEv.toDouble())
        put("development_push", c.emulsionOverrides.developmentPush.toDouble())
        put("grain_scale", c.emulsionOverrides.grainScale.toDouble())
        put("auto_metering", c.printAdjustments.autoMetering)
        put("density_offset", c.printAdjustments.densityOffset.toDouble())
        put("printer_light_r", c.printAdjustments.printerLightR.toDouble())
        put("printer_light_g", c.printAdjustments.printerLightG.toDouble())
        put("printer_light_b", c.printAdjustments.printerLightB.toDouble())
        put("contrast_offset", c.printAdjustments.contrastOffset.toDouble())
        put("ca_strength", c.optics.caStrength.toDouble())
        put("edge_softness", c.optics.edgeSoftness.toDouble())
        put("vignette", c.optics.vignette.toDouble())
        put("glow", c.optics.glow.toDouble())
        put("halation", c.optics.halation.toDouble())
    }

    companion object {
        const val SCHEMA_VERSION_V2 = 2
        const val SCHEMA_V2_FLOAT_ARRAY_SIZE = 18

        val DEFAULT: DigitalFilmRecipe = DigitalEmulsionCatalog.findById(DigitalEmulsionCatalog.ID_DEFAULT).toRecipe()

        fun forEmulsion(emulsionId: String?): DigitalFilmRecipe =
            DigitalEmulsionCatalog.findById(emulsionId).toRecipe()

        fun resolveNativeColorEngineMode(enableLutOpticalFinish: Boolean): Int =
            if (enableLutOpticalFinish) 4 else 5

        fun fromNativeFloatArray(arr: FloatArray?): DigitalFilmRecipe {
            if (arr == null || arr.size < SCHEMA_V2_FLOAT_ARRAY_SIZE) {
                return DEFAULT
            }
            val emulsion = DigitalEmulsionCatalog.findByWireIndex(arr[1].toInt())
            val print = DigitalPrintCatalog.findByWireIndex(arr[2].toInt())
            return DigitalFilmRecipe(
                schemaVersion = SCHEMA_VERSION_V2,
                emulsionId = emulsion.id,
                printStyleId = print.id,
                emulsionOverrides = EmulsionOverrides(
                    exposureRatingEv = arr[4],
                    developmentPush = arr[5],
                    grainScale = arr[6]
                ),
                printAdjustments = PrintAdjustments(
                    autoMetering = arr[7] >= 0.5f,
                    densityOffset = arr[8],
                    printerLightR = arr[9],
                    printerLightG = arr[10],
                    printerLightB = arr[11],
                    contrastOffset = arr[12]
                ),
                optics = LensOpticsParams(
                    caStrength = arr[13],
                    edgeSoftness = arr[14],
                    vignette = arr[15],
                    glow = arr[16],
                    halation = arr[17]
                )
            ).clamped()
        }

        fun fromJson(obj: JSONObject?): DigitalFilmRecipe? {
            if (obj == null) return null
            val schemaVer = obj.optInt("schema_version", 1)
            if (schemaVer < SCHEMA_VERSION_V2 && obj.has("preset_id")) {
                val legacyId = obj.optString("preset_id", DigitalEmulsionCatalog.ID_DEFAULT)
                val mappedId = when (legacyId) {
                    "neutral", "air", "nocturne", "silver_mono" -> legacyId
                    else -> DigitalEmulsionCatalog.ID_DEFAULT
                }
                val base = forEmulsion(mappedId)
                return base.copy(
                    optics = base.optics.copy(
                        glow = obj.optDouble("glow", base.optics.glow.toDouble()).toFloat(),
                        halation = obj.optDouble("halation", base.optics.halation.toDouble()).toFloat()
                    )
                ).clamped()
            }

            val emulsionId = obj.optString("emulsion_id", DigitalEmulsionCatalog.ID_DEFAULT)
            val emulsion = DigitalEmulsionCatalog.findById(emulsionId)
            val printStyleId = obj.optString("print_style_id", emulsion.defaultPrintStyleId)
            return DigitalFilmRecipe(
                schemaVersion = SCHEMA_VERSION_V2,
                emulsionId = emulsion.id,
                printStyleId = DigitalPrintCatalog.findById(printStyleId).id,
                emulsionOverrides = EmulsionOverrides(
                    exposureRatingEv = obj.optDouble("exposure_rating_ev", 0.0).toFloat(),
                    developmentPush = obj.optDouble("development_push", 0.0).toFloat(),
                    grainScale = obj.optDouble("grain_scale", 1.0).toFloat()
                ),
                printAdjustments = PrintAdjustments(
                    autoMetering = obj.optBoolean("auto_metering", true),
                    densityOffset = obj.optDouble("density_offset", 0.0).toFloat(),
                    printerLightR = obj.optDouble("printer_light_r", 0.0).toFloat(),
                    printerLightG = obj.optDouble("printer_light_g", 0.0).toFloat(),
                    printerLightB = obj.optDouble("printer_light_b", 0.0).toFloat(),
                    contrastOffset = obj.optDouble("contrast_offset", 0.0).toFloat()
                ),
                optics = LensOpticsParams(
                    caStrength = obj.optDouble("ca_strength", emulsion.defaultOptics.caStrength.toDouble()).toFloat(),
                    edgeSoftness = obj.optDouble("edge_softness", emulsion.defaultOptics.edgeSoftness.toDouble()).toFloat(),
                    vignette = obj.optDouble("vignette", emulsion.defaultOptics.vignette.toDouble()).toFloat(),
                    glow = obj.optDouble("glow", emulsion.defaultOptics.glow.toDouble()).toFloat(),
                    halation = obj.optDouble("halation", emulsion.defaultOptics.halation.toDouble()).toFloat()
                )
            ).clamped()
        }
    }
}
