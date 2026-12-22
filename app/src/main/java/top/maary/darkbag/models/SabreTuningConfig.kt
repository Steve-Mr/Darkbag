package top.maary.darkbag.models

import java.util.Locale

/**
 * Immutable experimental GPU Sabre & dynamic underexposure tuning parameters.
 *
 * Guardrail limits protect core imaging invariants:
 * - Zero sharpening truly bypasses Pass 4; upper bound prevents ringing/overshoot.
 * - Kernel scale bounds keep subpixel coverage and avoid waxy over-smoothing.
 * - Motion strictness bounds balance deghosting vs. multi-frame noise reduction.
 * - 3x3 luma clamping and Pass 2 minimum sampling radius remain hardcoded in GLSL.
 */
data class SabreTuningConfig(
    val enabled: Boolean = false,
    val sharpenStrength: Float = DEFAULT_SHARPEN_STRENGTH,
    val coringThreshold: Float = DEFAULT_CORING_THRESHOLD,
    val kernelScale: Float = DEFAULT_KERNEL_SCALE,
    val motionStrictness: Float = DEFAULT_MOTION_STRICTNESS,
    val dynamicUnderexposureMaxEv: Float = DEFAULT_DYNAMIC_UE_CAP
) {
    fun sanitized(): SabreTuningConfig = copy(
        sharpenStrength = sanitizeRange(sharpenStrength, DEFAULT_SHARPEN_STRENGTH, MIN_SHARPEN_STRENGTH, MAX_SHARPEN_STRENGTH),
        coringThreshold = sanitizeRange(coringThreshold, DEFAULT_CORING_THRESHOLD, MIN_CORING_THRESHOLD, MAX_CORING_THRESHOLD),
        kernelScale = sanitizeRange(kernelScale, DEFAULT_KERNEL_SCALE, MIN_KERNEL_SCALE, MAX_KERNEL_SCALE),
        motionStrictness = sanitizeRange(motionStrictness, DEFAULT_MOTION_STRICTNESS, MIN_MOTION_STRICTNESS, MAX_MOTION_STRICTNESS),
        dynamicUnderexposureMaxEv = sanitizeUeCap(dynamicUnderexposureMaxEv)
    )

    fun effective(): SabreTuningConfig = if (enabled) sanitized() else DEFAULT

    /** Compact 4-float native contract for GPU Sabre: [sharpen, coring, kernelScale, motionStrictness]. */
    fun toNativeFloatArray(): FloatArray {
        val eff = effective()
        return floatArrayOf(
            eff.sharpenStrength,
            eff.coringThreshold,
            eff.kernelScale,
            eff.motionStrictness
        )
    }

    /** Returns the negative EV cap (e.g. -1.0f) when enabled and capped, or null for automatic uncapped behavior. */
    fun effectiveDynamicUnderexposureCap(): Float? =
        if (enabled) sanitized().dynamicUnderexposureMaxEv.takeIf { it < 0f } else null

    /** Concise single-line summary for EXIF UserComment & ImageDetails inspection; null when disabled. */
    fun formatMetadataSummary(): String? {
        if (!enabled) return null
        val s = sanitized()
        val base = String.format(
            Locale.US,
            "Sharp %.2f · Coring %.1fσ · Kernel %.2f× · Deghost %.2f×",
            s.sharpenStrength,
            s.coringThreshold,
            s.kernelScale,
            s.motionStrictness
        )
        return if (s.dynamicUnderexposureMaxEv < 0f) {
            base + String.format(Locale.US, " · Cap %.1f EV", s.dynamicUnderexposureMaxEv)
        } else {
            base
        }
    }

    companion object {
        const val DEFAULT_SHARPEN_STRENGTH = 0.15f
        const val MIN_SHARPEN_STRENGTH = 0.0f
        const val MAX_SHARPEN_STRENGTH = 0.60f

        const val DEFAULT_CORING_THRESHOLD = 2.0f
        const val MIN_CORING_THRESHOLD = 1.0f
        const val MAX_CORING_THRESHOLD = 4.0f

        const val DEFAULT_KERNEL_SCALE = 1.0f
        const val MIN_KERNEL_SCALE = 0.75f
        const val MAX_KERNEL_SCALE = 1.25f

        const val DEFAULT_MOTION_STRICTNESS = 1.0f
        const val MIN_MOTION_STRICTNESS = 0.5f
        const val MAX_MOTION_STRICTNESS = 2.0f

        /** 0.0f means automatic / uncapped dynamic underexposure. */
        const val DEFAULT_DYNAMIC_UE_CAP = 0.0f
        const val MIN_DYNAMIC_UE_CAP = -2.0f
        const val MAX_DYNAMIC_UE_CAP = -0.5f

        val DEFAULT = SabreTuningConfig()

        val PRESET_BALANCED = SabreTuningConfig(
            enabled = true,
            sharpenStrength = 0.15f,
            coringThreshold = 2.0f,
            kernelScale = 1.0f,
            motionStrictness = 1.0f,
            dynamicUnderexposureMaxEv = 0.0f
        )

        val PRESET_NATURAL_RAW = SabreTuningConfig(
            enabled = true,
            sharpenStrength = 0.0f,
            coringThreshold = 2.0f,
            kernelScale = 0.85f,
            motionStrictness = 1.35f,
            dynamicUnderexposureMaxEv = -1.0f
        )

        val PRESET_DETAIL = SabreTuningConfig(
            enabled = true,
            sharpenStrength = 0.35f,
            coringThreshold = 1.5f,
            kernelScale = 0.92f,
            motionStrictness = 1.15f,
            dynamicUnderexposureMaxEv = -2.0f
        )

        val SHARPEN_OPTIONS = listOf(0.0f, 0.05f, 0.10f, 0.15f, 0.25f, 0.35f, 0.50f, 0.60f)
        val CORING_OPTIONS = listOf(1.0f, 1.5f, 2.0f, 2.5f, 3.0f, 4.0f)
        val KERNEL_SCALE_OPTIONS = listOf(0.75f, 0.85f, 0.92f, 1.0f, 1.10f, 1.25f)
        val MOTION_STRICTNESS_OPTIONS = listOf(0.5f, 0.75f, 1.0f, 1.35f, 1.70f, 2.0f)
        val DYNAMIC_UE_CAP_OPTIONS = listOf(0.0f, -0.5f, -1.0f, -1.5f, -2.0f)

        private fun sanitizeRange(value: Float, fallback: Float, min: Float, max: Float): Float =
            if (value.isFinite()) value.coerceIn(min, max) else fallback

        private fun sanitizeUeCap(value: Float): Float =
            if (!value.isFinite() || value >= 0f) 0.0f else value.coerceIn(MIN_DYNAMIC_UE_CAP, MAX_DYNAMIC_UE_CAP)
    }
}
