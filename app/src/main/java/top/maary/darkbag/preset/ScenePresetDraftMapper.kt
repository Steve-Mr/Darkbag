package top.maary.darkbag.preset

import top.maary.darkbag.models.ColorLook
import top.maary.darkbag.models.BasicAdjustments
import top.maary.darkbag.models.FilmRecipe
import top.maary.darkbag.models.ScenePreset
import top.maary.darkbag.models.ScenePresetCaptureConfig
import top.maary.darkbag.models.ScenePresetCategory
import top.maary.darkbag.processor.ColorProcessor
import top.maary.darkbag.utils.LensType
import java.util.UUID
import kotlin.math.abs

/**
 * Mutable-friendly editor draft representing a [ScenePreset] being created,
 * cloned from a built-in preset, or edited in place.
 */
data class ScenePresetDraft(
    val editingPresetId: String? = null,
    val isCloningBuiltIn: Boolean = false,
    val sourceBuiltInId: String? = null,
    val name: String = "",
    val tip: String = "",
    val preferredLensTypes: List<LensType> = listOf(LensType.WIDE),
    val evStops: Float = 0f,
    val saveRaw: Boolean? = null,
    val hdrBurstCount: Int? = null,
    val hdrUnderexposureMode: String? = null,
    val renderAdjustments: BasicAdjustments = BasicAdjustments(),
    val colorEngineMode: Int? = null,
    val log: String? = null,
    val lut: String? = null,
    val filmRecipe: FilmRecipe? = null,
    val compositionTemplateId: String? = null
)

/**
 * Pure domain mapper between [ScenePreset] and [ScenePresetDraft] with
 * clamping, normalization, lens-order canonicalization, and dirty-state checks.
 */
object ScenePresetDraftMapper {

    const val EV_MIN = -2.0f
    const val EV_MAX = 2.0f
    const val RENDER_EXPOSURE_MIN = -2.0f
    const val RENDER_EXPOSURE_MAX = 2.0f
    const val TONE_MIN = -1.0f
    const val TONE_MAX = 1.0f
    const val WB_TEMP_MIN = -100f
    const val WB_TEMP_MAX = 100f
    const val WB_TINT_MIN = -80f
    const val WB_TINT_MAX = 80f
    const val WB_KELVIN_MIN = 2000f
    const val WB_KELVIN_MAX = 10000f
    private const val FLOAT_EPSILON = 0.001f

    private val CANONICAL_LENS_ORDER = listOf(
        LensType.ULTRA_WIDE,
        LensType.WIDE,
        LensType.TELE
    )

    fun fromPreset(
        preset: ScenePreset,
        resolvedName: String,
        resolvedTip: String,
        copySuffix: String
    ): ScenePresetDraft {
        val canonicalLenses = normalizeLenses(preset.captureConfig.preferredLensTypes)
        val isClone = preset.isBuiltIn
        val name = if (isClone) {
            "$resolvedName $copySuffix".trim()
        } else {
            resolvedName
        }
        return ScenePresetDraft(
            editingPresetId = if (isClone) null else preset.id,
            isCloningBuiltIn = isClone,
            sourceBuiltInId = if (isClone) preset.id else null,
            name = name,
            tip = resolvedTip,
            preferredLensTypes = canonicalLenses,
            evStops = preset.captureConfig.evStops.coerceIn(EV_MIN, EV_MAX),
            saveRaw = preset.captureConfig.saveRaw,
            hdrBurstCount = preset.captureConfig.hdrBurstCount?.coerceIn(3, 8),
            hdrUnderexposureMode = preset.captureConfig.hdrUnderexposureMode?.takeIf { it.isNotBlank() },
            renderAdjustments = clampAdjustments(preset.renderAdjustments),
            colorEngineMode = normalizeEngine(preset.colorEngineMode),
            log = normalizeSelection(preset.log),
            lut = normalizeSelection(preset.lut),
            filmRecipe = preset.filmRecipe,
            compositionTemplateId = preset.compositionTemplateId?.takeIf { it.isNotBlank() }
        )
    }

    fun createBlank(defaultName: String): ScenePresetDraft {
        return ScenePresetDraft(
            name = defaultName,
            preferredLensTypes = listOf(LensType.WIDE)
        )
    }

    fun toggleLens(current: List<LensType>, lens: LensType): List<LensType> {
        val normalized = normalizeLenses(current).toMutableSet()
        if (normalized.contains(lens)) {
            if (normalized.size > 1) {
                normalized.remove(lens)
            }
        } else {
            normalized.add(lens)
        }
        return CANONICAL_LENS_ORDER.filter { it in normalized }
            .ifEmpty { listOf(LensType.WIDE) }
    }

    fun toScenePreset(
        draft: ScenePresetDraft,
        fallbackName: String,
        idGenerator: () -> String = { "custom_${UUID.randomUUID().toString().take(8)}" }
    ): ScenePreset {
        val cleanName = draft.name.trim().ifBlank { fallbackName.trim().ifBlank { "Custom" } }
        val cleanTip = draft.tip.trim().takeIf { it.isNotBlank() }
        val cleanLenses = normalizeLenses(draft.preferredLensTypes)
        val log = normalizeSelection(draft.log)
        val lut = normalizeSelection(draft.lut)
        val film = if (log == null && lut == null) {
            draft.filmRecipe ?: if (draft.colorEngineMode == ColorProcessor.COLOR_ENGINE_C41_FILM) FilmRecipe() else null
        } else null
        val clampedAdj = clampAdjustments(draft.renderAdjustments)
        val normalizedAdj = if (clampedAdj.wbMode == 2) {
            clampedAdj.copy(wbTempOffset = 0f, wbTintOffset = 0f)
        } else {
            clampedAdj
        }

        return ScenePreset(
            id = draft.editingPresetId?.takeIf { it.isNotBlank() } ?: idGenerator(),
            isBuiltIn = false,
            nameResId = 0,
            customName = cleanName,
            tipResId = 0,
            customTip = cleanTip,
            category = ScenePresetCategory.CUSTOM,
            captureConfig = ScenePresetCaptureConfig(
                preferredLensTypes = cleanLenses,
                evStops = draft.evStops.coerceIn(EV_MIN, EV_MAX),
                saveRaw = draft.saveRaw,
                hdrBurstCount = draft.hdrBurstCount?.coerceIn(3, 8),
                hdrUnderexposureMode = draft.hdrUnderexposureMode?.takeIf { it.isNotBlank() }
            ),
            renderAdjustments = normalizedAdj,
            colorEngineMode = normalizeEngine(draft.colorEngineMode)
                ?.takeUnless { it == ColorProcessor.COLOR_ENGINE_C41_FILM && film == null },
            log = log,
            lut = lut,
            filmRecipe = film,
            compositionTemplateId = draft.compositionTemplateId?.takeIf { it.isNotBlank() }
        )
    }

    fun hasUnsavedChanges(initial: ScenePresetDraft, current: ScenePresetDraft): Boolean {
        if (initial.name.trim() != current.name.trim()) return true
        if (initial.tip.trim() != current.tip.trim()) return true
        if (normalizeLenses(initial.preferredLensTypes) != normalizeLenses(current.preferredLensTypes)) return true
        if (abs(initial.evStops - current.evStops) > FLOAT_EPSILON) return true
        if (initial.saveRaw != current.saveRaw) return true
        if (initial.hdrBurstCount != current.hdrBurstCount) return true
        if (initial.hdrUnderexposureMode?.takeIf { it.isNotBlank() } !=
            current.hdrUnderexposureMode?.takeIf { it.isNotBlank() }
        ) return true
        if (initial.colorEngineMode != current.colorEngineMode) return true
        if (initial.filmRecipe != current.filmRecipe) return true
        if (normalizeSelection(initial.log) != normalizeSelection(current.log)) return true
        if (normalizeSelection(initial.lut) != normalizeSelection(current.lut)) return true
        if (initial.compositionTemplateId?.takeIf { it.isNotBlank() } !=
            current.compositionTemplateId?.takeIf { it.isNotBlank() }
        ) return true

        val a = clampAdjustments(initial.renderAdjustments)
        val b = clampAdjustments(current.renderAdjustments)
        return abs(a.exposure - b.exposure) > FLOAT_EPSILON ||
            abs(a.contrast - b.contrast) > FLOAT_EPSILON ||
            abs(a.saturation - b.saturation) > FLOAT_EPSILON ||
            abs(a.highlights - b.highlights) > FLOAT_EPSILON ||
            abs(a.shadows - b.shadows) > FLOAT_EPSILON ||
            abs(a.whites - b.whites) > FLOAT_EPSILON ||
            abs(a.blacks - b.blacks) > FLOAT_EPSILON ||
            a.wbMode != b.wbMode ||
            abs(a.wbTempOffset - b.wbTempOffset) > FLOAT_EPSILON ||
            abs(a.wbTintOffset - b.wbTintOffset) > FLOAT_EPSILON ||
            abs(a.wbManualTempK - b.wbManualTempK) > FLOAT_EPSILON
    }

    private fun normalizeEngine(mode: Int?): Int? =
        if (mode == ColorProcessor.COLOR_ENGINE_C41_FILM || mode == ColorLook.Everyday.ID) mode else mode?.coerceIn(0, 3)

    private fun normalizeSelection(name: String?): String? =
        name?.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) }

    private fun normalizeLenses(lenses: List<LensType>): List<LensType> {
        val valid = lenses.filter { it != LensType.UNKNOWN }.toSet()
        if (valid.isEmpty()) return listOf(LensType.WIDE)
        return CANONICAL_LENS_ORDER.filter { it in valid }
    }

    private fun clampAdjustments(adj: BasicAdjustments): BasicAdjustments {
        return adj.copy(
            exposure = adj.exposure.coerceIn(RENDER_EXPOSURE_MIN, RENDER_EXPOSURE_MAX),
            contrast = adj.contrast.coerceIn(TONE_MIN, TONE_MAX),
            saturation = adj.saturation.coerceIn(TONE_MIN, TONE_MAX),
            highlights = adj.highlights.coerceIn(TONE_MIN, TONE_MAX),
            shadows = adj.shadows.coerceIn(TONE_MIN, TONE_MAX),
            whites = adj.whites.coerceIn(TONE_MIN, TONE_MAX),
            blacks = adj.blacks.coerceIn(TONE_MIN, TONE_MAX),
            wbMode = adj.wbMode.coerceIn(0, 2),
            wbTempOffset = adj.wbTempOffset.coerceIn(WB_TEMP_MIN, WB_TEMP_MAX),
            wbTintOffset = adj.wbTintOffset.coerceIn(WB_TINT_MIN, WB_TINT_MAX),
            wbManualTempK = adj.wbManualTempK.coerceIn(WB_KELVIN_MIN, WB_KELVIN_MAX)
        )
    }
}
