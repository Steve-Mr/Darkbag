package top.maary.darkbag.models

import android.content.Context
import androidx.annotation.StringRes
import top.maary.darkbag.utils.LensType

/**
 * Category grouping for scene presets in the Bento selector sheet.
 */
enum class ScenePresetCategory {
    ALL,
    NATURAL_LIGHT,
    NIGHT_NEON,
    PORTRAIT_DAILY,
    CUSTOM
}

/**
 * Hardware capture intent associated with a [ScenePreset].
 */
data class ScenePresetCaptureConfig(
    val preferredLensTypes: List<LensType> = listOf(LensType.WIDE),
    val evStops: Float = 0f,
    val saveRaw: Boolean? = true,
    val hdrBurstCount: Int? = null,
    val hdrUnderexposureMode: String? = null
)

/**
 * Controls which dimensions of a [ScenePreset] are applied during camera shooting.
 */
data class PresetApplyScope(
    val applyLens: Boolean = true,
    val applyExposureAndRaw: Boolean = true,
    val applyColor: Boolean = true,
    val applyComposition: Boolean = true
)

/**
 * Unified Scene Preset (Cheat Sheet) combining hardware capture guidance
 * with non-destructive Darkroom/ColorPipe rendering adjustments.
 */
data class ScenePreset(
    val id: String,
    val isBuiltIn: Boolean = true,
    @StringRes val nameResId: Int = 0,
    val customName: String? = null,
    @StringRes val tipResId: Int = 0,
    val customTip: String? = null,
    val category: ScenePresetCategory = ScenePresetCategory.NATURAL_LIGHT,
    val captureConfig: ScenePresetCaptureConfig = ScenePresetCaptureConfig(),
    val renderAdjustments: BasicAdjustments = BasicAdjustments(),
    val colorEngineMode: Int? = null,
    val log: String? = null,
    val lut: String? = null,
    val filmRecipe: FilmRecipe? = null,
    val compositionTemplateId: String? = null
) {
    /** A tone-only preset inherits the look. Film must never inherit a global Log or LUT. */
    fun resolveColorLook(fallback: ColorLook): ColorLook {
        val hasLogLut = !log.isNullOrBlank() || !lut.isNullOrBlank()
        if (!hasLogLut && filmRecipe == null && colorEngineMode == null) return fallback

        // Older editor presets can override one of Log/LUT and leave the other on Follow Global.
        val inherited = (fallback as? ColorLook.LogLut)?.takeIf { hasLogLut && filmRecipe == null }
        return ColorLook.fromLegacy(
            logName = log?.takeIf { it.isNotBlank() } ?: inherited?.logCurve,
            lutName = lut?.takeIf { it.isNotBlank() } ?: inherited?.lutFileName,
            filmRecipe = filmRecipe,
            standardEngineMode = colorEngineMode ?: (fallback as? ColorLook.Standard)?.engineMode ?: 2
        )
    }

    /** Store the same engine and mutually exclusive recipe fields as a captured edit. */
    fun withColorLook(look: ColorLook, fallbackStandardEngine: Int): ScenePreset {
        val config = EditConfig(colorEngineMode = fallbackStandardEngine).withColorLook(look)
        return copy(
            colorEngineMode = config.colorEngineMode,
            log = config.log?.takeUnless { it == "None" },
            lut = config.lut?.takeUnless { it == "None" },
            filmRecipe = config.filmRecipe
        )
    }

    fun resolveName(context: Context): String {
        return when {
            !customName.isNullOrBlank() -> customName
            nameResId != 0 -> context.getString(nameResId)
            else -> id
        }
    }

    fun resolveTip(context: Context): String {
        return when {
            !customTip.isNullOrBlank() -> customTip
            tipResId != 0 -> context.getString(tipResId)
            else -> ""
        }
    }
}
