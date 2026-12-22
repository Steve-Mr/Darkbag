package top.maary.darkbag.preset

import android.util.Range
import android.util.Rational
import top.maary.darkbag.models.BasicAdjustments
import top.maary.darkbag.models.PresetApplyScope
import top.maary.darkbag.models.ScenePreset
import top.maary.darkbag.utils.LensInfo
import top.maary.darkbag.utils.LensType
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure domain helpers for resolving [ScenePreset] EV stops, lens mappings,
 * and two-layer (Preset baseline + Manual override) rendering adjustments.
 */
object ScenePresetResolver {

    private const val DEFAULT_EV_STEP = 1f / 3f

    fun stepToFloat(step: Rational?): Float {
        if (step == null || step.denominator == 0) return DEFAULT_EV_STEP
        val value = step.toFloat()
        return if (value > 0f) value else DEFAULT_EV_STEP
    }

    /**
     * Converts target EV stops (e.g. -0.3, -0.7, +0.5) to hardware Camera2
     * [android.hardware.camera2.CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION] step index.
     */
    fun evStopsToCompensationIndex(
        evStops: Float,
        step: Rational?,
        range: Range<Int>?
    ): Int {
        val stepEv = stepToFloat(step)
        val rawIndex = (evStops / stepEv).roundToInt()
        return if (range != null) rawIndex.coerceIn(range.lower, range.upper) else rawIndex
    }

    /**
     * Converts a hardware EV compensation index into EV stops using the device step size.
     */
    fun compensationIndexToEvStops(index: Int, step: Rational?): Float {
        return index * stepToFloat(step)
    }

    fun formatEvStops(evStops: Float): String {
        if (abs(evStops) < 0.05f) return "0.0"
        return String.format(Locale.US, "%+.1f", evStops)
    }

    /**
     * Resolves the best matching physical lens for [preferredTypes] in order,
     * falling back to the primary WIDE lens when preferred roles are unavailable.
     */
    fun resolveTargetLens(
        preferredTypes: List<LensType>,
        availableLenses: List<LensInfo>,
        facing: Int
    ): LensInfo? {
        val physicalCandidates = availableLenses.filter { it.facing == facing && !it.isZoomPreset }
        if (physicalCandidates.isEmpty()) return null

        for (role in preferredTypes) {
            matchLensForRole(role, physicalCandidates)?.let { return it }
        }
        return matchLensForRole(LensType.WIDE, physicalCandidates) ?: physicalCandidates.firstOrNull()
    }

    /**
     * Resolves all distinct physical lenses matching any role in [preferredTypes],
     * preserving priority order.
     */
    fun resolveRecommendedLenses(
        preferredTypes: List<LensType>,
        availableLenses: List<LensInfo>,
        facing: Int
    ): List<LensInfo> {
        val physicalCandidates = availableLenses.filter { it.facing == facing && !it.isZoomPreset }
        if (physicalCandidates.isEmpty()) return emptyList()

        val result = mutableListOf<LensInfo>()
        for (role in preferredTypes) {
            val matched = matchLensForRole(role, physicalCandidates)
            if (matched != null && result.none { it.sensorId == matched.sensorId }) {
                result.add(matched)
            }
        }
        return result
    }

    private fun matchLensForRole(role: LensType, candidates: List<LensInfo>): LensInfo? {
        val typed = candidates.filter { it.type == role }
        return when (role) {
            LensType.ULTRA_WIDE -> {
                typed.minByOrNull { it.multiplier }
                    ?: candidates.filter { it.multiplier < 0.9f }.minByOrNull { it.multiplier }
            }
            LensType.WIDE -> {
                typed.minByOrNull { abs(it.multiplier - 1.0f) }
                    ?: candidates.minByOrNull { abs(it.multiplier - 1.0f) }
            }
            LensType.TELE -> {
                val teleCandidates = typed.ifEmpty { candidates.filter { it.multiplier >= 1.8f } }
                teleCandidates.firstOrNull { it.multiplier in 2.0f..4.0f }
                    ?: teleCandidates.minByOrNull { it.multiplier }
            }
            LensType.UNKNOWN -> null
        }
    }

    /**
     * Merges Layer 1 (preset baseline) with Layer 2 (manual WB override) for rendering.
     */
    fun resolveEffectiveRenderAdjustments(
        preset: ScenePreset?,
        scope: PresetApplyScope,
        manualWbMode: Int? = null,
        manualWbTempK: Float? = null
    ): BasicAdjustments? {
        if (preset == null || !scope.applyColor) return null
        val base = preset.renderAdjustments
        return if (manualWbMode == 2 && manualWbTempK != null) {
            base.copy(
                wbMode = 2,
                wbTempOffset = 0f,
                wbTintOffset = 0f,
                wbManualTempK = manualWbTempK
            )
        } else {
            base
        }
    }
}
