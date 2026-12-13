package top.maary.darkbag.models

import android.content.Context
import androidx.annotation.StringRes
import top.maary.darkbag.pipeline.model.DigitalFilmRecipe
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
    val applyColor: Boolean = true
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
    val digitalFilmRecipe: DigitalFilmRecipe? = null,
    val enableLutOpticalFinish: Boolean? = null
) {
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
