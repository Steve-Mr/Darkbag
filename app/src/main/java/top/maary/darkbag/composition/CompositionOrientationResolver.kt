package top.maary.darkbag.composition

import android.view.Surface
import top.maary.darkbag.models.CompositionOrientationPolicy

/**
 * Pure orientation resolution mapping physical `OrientationEventListener` degrees
 * (`0 / 90 / 180 / 270` CW) into rotated canvas angles, IMU `Surface.ROTATION_*`
 * frames, and mismatch hint state.
 */
object CompositionOrientationResolver {

    enum class SuggestedOrientation {
        PORTRAIT,
        LANDSCAPE
    }

    data class OrientationResolution(
        val overlayRotationDegrees: Int,
        val imuSurfaceRotation: Int,
        val isOrientationMismatch: Boolean,
        val suggestedOrientation: SuggestedOrientation?
    )

    fun normalizeDegrees(degrees: Int): Int {
        val mod = ((degrees % 360) + 360) % 360
        return when {
            mod in 45 until 135 -> 90
            mod in 135 until 225 -> 180
            mod in 225 until 315 -> 270
            else -> 0
        }
    }

    /**
     * Converts `OrientationEventListener` CW device degrees to the CW canvas rotation
     * needed to keep overlay graphics upright for the photographer:
     * - `0°` -> `0°`
     * - `270°` (CCW landscape, right edge up) -> `90°`
     * - `180°` (upside down) -> `180°`
     * - `90°` (CW landscape, left edge up) -> `270°`
     */
    fun toOverlayRotation(deviceOrientationDegrees: Int): Int = when (normalizeDegrees(deviceOrientationDegrees)) {
        90 -> 270
        180 -> 180
        270 -> 90
        else -> 0
    }

    fun toSurfaceRotation(overlayRotationDegrees: Int): Int = when (normalizeDegrees(overlayRotationDegrees)) {
        90 -> Surface.ROTATION_90
        180 -> Surface.ROTATION_180
        270 -> Surface.ROTATION_270
        else -> Surface.ROTATION_0
    }

    fun resolveEffectivePolicy(
        policy: CompositionOrientationPolicy,
        referenceAspectRatio: Float? = null
    ): CompositionOrientationPolicy = when (policy) {
        CompositionOrientationPolicy.MATCH_REFERENCE_ASPECT -> when {
            referenceAspectRatio == null || referenceAspectRatio <= 0f -> CompositionOrientationPolicy.AUTO_ROTATE
            referenceAspectRatio > 1.15f -> CompositionOrientationPolicy.LANDSCAPE_ONLY
            referenceAspectRatio < 0.87f -> CompositionOrientationPolicy.PORTRAIT_ONLY
            else -> CompositionOrientationPolicy.AUTO_ROTATE
        }
        else -> policy
    }

    fun resolve(
        policy: CompositionOrientationPolicy,
        deviceOrientationDegrees: Int,
        lastResolvedRotation: Int = 0,
        referenceAspectRatio: Float? = null
    ): OrientationResolution {
        val normalizedDevice = normalizeDegrees(deviceOrientationDegrees)
        val physicalOverlay = toOverlayRotation(normalizedDevice)
        val lastNormalized = normalizeDegrees(lastResolvedRotation)

        val effectivePolicy = resolveEffectivePolicy(policy, referenceAspectRatio)

        return when (effectivePolicy) {
            CompositionOrientationPolicy.AUTO_ROTATE,
            CompositionOrientationPolicy.MATCH_REFERENCE_ASPECT -> OrientationResolution(
                overlayRotationDegrees = physicalOverlay,
                imuSurfaceRotation = toSurfaceRotation(physicalOverlay),
                isOrientationMismatch = false,
                suggestedOrientation = null
            )
            CompositionOrientationPolicy.PORTRAIT_ONLY -> {
                val isPortraitDevice = normalizedDevice == 0 || normalizedDevice == 180
                if (isPortraitDevice) {
                    OrientationResolution(
                        overlayRotationDegrees = physicalOverlay,
                        imuSurfaceRotation = toSurfaceRotation(physicalOverlay),
                        isOrientationMismatch = false,
                        suggestedOrientation = null
                    )
                } else {
                    val lockedRotation = if (lastNormalized == 180) 180 else 0
                    OrientationResolution(
                        overlayRotationDegrees = lockedRotation,
                        imuSurfaceRotation = toSurfaceRotation(lockedRotation),
                        isOrientationMismatch = true,
                        suggestedOrientation = SuggestedOrientation.PORTRAIT
                    )
                }
            }
            CompositionOrientationPolicy.LANDSCAPE_ONLY -> {
                val isLandscapeDevice = normalizedDevice == 90 || normalizedDevice == 270
                if (isLandscapeDevice) {
                    OrientationResolution(
                        overlayRotationDegrees = physicalOverlay,
                        imuSurfaceRotation = toSurfaceRotation(physicalOverlay),
                        isOrientationMismatch = false,
                        suggestedOrientation = null
                    )
                } else {
                    val lockedRotation = if (lastNormalized == 270) 270 else 90
                    OrientationResolution(
                        overlayRotationDegrees = lockedRotation,
                        imuSurfaceRotation = toSurfaceRotation(lockedRotation),
                        isOrientationMismatch = true,
                        suggestedOrientation = SuggestedOrientation.LANDSCAPE
                    )
                }
            }
        }
    }
}
