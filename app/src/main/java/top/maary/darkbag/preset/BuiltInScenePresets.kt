package top.maary.darkbag.preset

import top.maary.darkbag.R
import top.maary.darkbag.models.BasicAdjustments
import top.maary.darkbag.models.ScenePreset
import top.maary.darkbag.models.ScenePresetCaptureConfig
import top.maary.darkbag.models.ScenePresetCategory
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.utils.LensType

/**
 * Built-in 13-scene photography Cheat Sheet presets.
 */
object BuiltInScenePresets {

    val ALL: List<ScenePreset> = listOf(
        ScenePreset(
            id = "golden_hour",
            nameResId = R.string.preset_name_golden_hour,
            tipResId = R.string.preset_tip_golden_hour,
            category = ScenePresetCategory.NATURAL_LIGHT,
            captureConfig = ScenePresetCaptureConfig(
                preferredLensTypes = listOf(LensType.WIDE, LensType.TELE),
                evStops = -0.3f,
                saveRaw = true
            ),
            renderAdjustments = BasicAdjustments(
                contrast = 0.05f,
                saturation = 0.08f,
                highlights = -0.25f,
                shadows = 0.30f,
                wbMode = PreferenceKeys.WB_STRATEGY_AMBIENCE,
                wbTempOffset = 16f,
                wbTintOffset = 3f
            )
        ),
        ScenePreset(
            id = "harsh_noon",
            nameResId = R.string.preset_name_harsh_noon,
            tipResId = R.string.preset_tip_harsh_noon,
            category = ScenePresetCategory.NATURAL_LIGHT,
            captureConfig = ScenePresetCaptureConfig(
                preferredLensTypes = listOf(LensType.ULTRA_WIDE),
                evStops = -0.7f,
                saveRaw = true
            ),
            renderAdjustments = BasicAdjustments(
                contrast = 0.25f,
                highlights = -0.50f,
                shadows = -0.08f,
                wbMode = PreferenceKeys.WB_STRATEGY_NEUTRAL
            )
        ),
        ScenePreset(
            id = "blue_hour",
            nameResId = R.string.preset_name_blue_hour,
            tipResId = R.string.preset_tip_blue_hour,
            category = ScenePresetCategory.NIGHT_NEON,
            captureConfig = ScenePresetCaptureConfig(
                preferredLensTypes = listOf(LensType.WIDE),
                evStops = -0.3f,
                saveRaw = true,
                hdrBurstCount = 6
            ),
            renderAdjustments = BasicAdjustments(
                contrast = 0.08f,
                highlights = -0.35f,
                shadows = 0.15f,
                wbMode = PreferenceKeys.WB_STRATEGY_NEUTRAL,
                wbTempOffset = -18f,
                wbTintOffset = -2f
            )
        ),
        ScenePreset(
            id = "night_street",
            nameResId = R.string.preset_name_night_street,
            tipResId = R.string.preset_tip_night_street,
            category = ScenePresetCategory.NIGHT_NEON,
            captureConfig = ScenePresetCaptureConfig(
                preferredLensTypes = listOf(LensType.WIDE),
                evStops = -0.7f,
                saveRaw = true,
                hdrBurstCount = 7
            ),
            renderAdjustments = BasicAdjustments(
                contrast = 0.15f,
                highlights = -0.55f,
                shadows = 0.10f,
                blacks = -0.25f,
                wbMode = PreferenceKeys.WB_STRATEGY_AMBIENCE,
                wbTempOffset = -6f
            )
        ),
        ScenePreset(
            id = "interiors",
            nameResId = R.string.preset_name_interiors,
            tipResId = R.string.preset_tip_interiors,
            category = ScenePresetCategory.PORTRAIT_DAILY,
            captureConfig = ScenePresetCaptureConfig(
                preferredLensTypes = listOf(LensType.ULTRA_WIDE),
                evStops = 0.3f,
                saveRaw = true
            ),
            renderAdjustments = BasicAdjustments(
                contrast = 0.05f,
                highlights = -0.20f,
                shadows = 0.35f,
                wbMode = PreferenceKeys.WB_STRATEGY_NEUTRAL,
                wbTempOffset = -4f
            ),
            compositionTemplateId = "arch_corridor_symmetry"
        ),
        ScenePreset(
            id = "cars",
            nameResId = R.string.preset_name_cars,
            tipResId = R.string.preset_tip_cars,
            category = ScenePresetCategory.PORTRAIT_DAILY,
            captureConfig = ScenePresetCaptureConfig(
                preferredLensTypes = listOf(LensType.TELE),
                evStops = -0.3f,
                saveRaw = true
            ),
            renderAdjustments = BasicAdjustments(
                contrast = 0.25f,
                saturation = 0.05f,
                highlights = -0.30f,
                shadows = -0.15f,
                blacks = -0.15f,
                wbMode = PreferenceKeys.WB_STRATEGY_NEUTRAL,
                wbTempOffset = -4f
            ),
            compositionTemplateId = "arch_low_angle"
        ),
        ScenePreset(
            id = "food",
            nameResId = R.string.preset_name_food,
            tipResId = R.string.preset_tip_food,
            category = ScenePresetCategory.PORTRAIT_DAILY,
            captureConfig = ScenePresetCaptureConfig(
                preferredLensTypes = listOf(LensType.WIDE, LensType.TELE),
                evStops = 0.0f,
                saveRaw = null
            ),
            renderAdjustments = BasicAdjustments(
                contrast = 0.08f,
                saturation = 0.18f,
                shadows = 0.15f,
                whites = 0.20f,
                wbMode = PreferenceKeys.WB_STRATEGY_NEUTRAL,
                wbTempOffset = 10f,
                wbTintOffset = 2f
            ),
            compositionTemplateId = "food_angle_45"
        ),
        ScenePreset(
            id = "portraits",
            nameResId = R.string.preset_name_portraits,
            tipResId = R.string.preset_tip_portraits,
            category = ScenePresetCategory.PORTRAIT_DAILY,
            captureConfig = ScenePresetCaptureConfig(
                preferredLensTypes = listOf(LensType.TELE),
                evStops = -0.3f,
                saveRaw = true
            ),
            renderAdjustments = BasicAdjustments(
                contrast = -0.05f,
                saturation = 0.05f,
                highlights = -0.15f,
                shadows = 0.28f,
                wbMode = PreferenceKeys.WB_STRATEGY_AMBIENCE,
                wbTempOffset = 10f,
                wbTintOffset = 4f
            ),
            compositionTemplateId = "portrait_half_rule"
        ),
        ScenePreset(
            id = "snow",
            nameResId = R.string.preset_name_snow,
            tipResId = R.string.preset_tip_snow,
            category = ScenePresetCategory.NATURAL_LIGHT,
            captureConfig = ScenePresetCaptureConfig(
                preferredLensTypes = listOf(LensType.WIDE),
                evStops = 0.5f,
                saveRaw = true
            ),
            renderAdjustments = BasicAdjustments(
                contrast = 0.10f,
                saturation = -0.05f,
                highlights = -0.15f,
                whites = 0.15f,
                wbMode = PreferenceKeys.WB_STRATEGY_NEUTRAL,
                wbTempOffset = 4f
            )
        ),
        ScenePreset(
            id = "rainy_city",
            nameResId = R.string.preset_name_rainy_city,
            tipResId = R.string.preset_tip_rainy_city,
            category = ScenePresetCategory.NIGHT_NEON,
            captureConfig = ScenePresetCaptureConfig(
                preferredLensTypes = listOf(LensType.WIDE, LensType.TELE),
                evStops = -0.3f,
                saveRaw = true
            ),
            renderAdjustments = BasicAdjustments(
                contrast = 0.22f,
                saturation = 0.10f,
                highlights = -0.30f,
                blacks = -0.15f,
                wbMode = PreferenceKeys.WB_STRATEGY_NEUTRAL,
                wbTempOffset = -14f,
                wbTintOffset = -3f
            )
        ),
        ScenePreset(
            id = "sunset_backlight",
            nameResId = R.string.preset_name_sunset_backlight,
            tipResId = R.string.preset_tip_sunset_backlight,
            category = ScenePresetCategory.NATURAL_LIGHT,
            captureConfig = ScenePresetCaptureConfig(
                preferredLensTypes = listOf(LensType.WIDE),
                evStops = -0.7f,
                saveRaw = true
            ),
            renderAdjustments = BasicAdjustments(
                contrast = 0.10f,
                saturation = 0.08f,
                highlights = -0.55f,
                shadows = 0.45f,
                wbMode = PreferenceKeys.WB_STRATEGY_AMBIENCE,
                wbTempOffset = 20f,
                wbTintOffset = 4f
            )
        ),
        ScenePreset(
            id = "neon",
            nameResId = R.string.preset_name_neon,
            tipResId = R.string.preset_tip_neon,
            category = ScenePresetCategory.NIGHT_NEON,
            captureConfig = ScenePresetCaptureConfig(
                preferredLensTypes = listOf(LensType.WIDE),
                evStops = -0.7f,
                saveRaw = true,
                hdrBurstCount = 6
            ),
            renderAdjustments = BasicAdjustments(
                contrast = 0.20f,
                saturation = -0.18f,
                highlights = -0.50f,
                blacks = -0.25f,
                wbMode = PreferenceKeys.WB_STRATEGY_NEUTRAL,
                wbTempOffset = -8f,
                wbTintOffset = 4f
            )
        ),
        ScenePreset(
            id = "landscapes",
            nameResId = R.string.preset_name_landscapes,
            tipResId = R.string.preset_tip_landscapes,
            category = ScenePresetCategory.NATURAL_LIGHT,
            captureConfig = ScenePresetCaptureConfig(
                preferredLensTypes = listOf(LensType.ULTRA_WIDE, LensType.TELE),
                evStops = -0.7f,
                saveRaw = true
            ),
            renderAdjustments = BasicAdjustments(
                contrast = 0.15f,
                saturation = 0.10f,
                highlights = -0.45f,
                shadows = 0.35f,
                wbMode = PreferenceKeys.WB_STRATEGY_NEUTRAL,
                wbTempOffset = 6f
            ),
            compositionTemplateId = "horizon_third"
        )
    )

    fun findById(id: String?): ScenePreset? {
        if (id.isNullOrBlank()) return null
        return ALL.firstOrNull { it.id == id }
    }
}
