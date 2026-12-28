package top.maary.darkbag.models

import android.content.Context
import androidx.annotation.StringRes
import top.maary.darkbag.utils.LensType

/**
 * Category grouping for composition guide templates in the Bento selector sheet.
 */
enum class CompositionCategory {
    ALL,
    GEOMETRY,
    PORTRAIT,
    STILL_LIFE,
    ARCHITECTURE,
    REFERENCE
}

/**
 * Orientation adaptation strategy for a [CompositionTemplate] when the device rotates physically.
 */
enum class CompositionOrientationPolicy {
    AUTO_ROTATE,
    PORTRAIT_ONLY,
    LANDSCAPE_ONLY,
    MATCH_REFERENCE_ASPECT
}

/**
 * Rendering strategy for a [CompositionTemplate] over the viewfinder.
 */
enum class CompositionOverlayMode {
    GEOMETRIC_GRID,
    VECTOR_GUIDE,
    REFERENCE_IMAGE
}

/**
 * Parametric geometric grid kinds scaled dynamically to any viewfinder aspect ratio.
 */
enum class GeometryKind {
    RULE_OF_THIRDS,
    GOLDEN_SPIRAL,
    GOLDEN_TRIANGLE,
    CENTER_SYMMETRY,
    DIAGONALS,
    HORIZON_LOWER_THIRD
}

/**
 * Optional IMU pitch/roll angle guidance paired with a composition template.
 * Pitch convention:
 * - `0°`: upright vertical (straight ahead)
 * - `-90°`: flat-lay straight down
 * - `-45°`: 45° downward tabletop shot
 * - `+12°..+18°`: low-angle upward tilt
 */
data class AngleGuidance(
    val targetPitchDeg: Float,
    val toleranceDeg: Float = 6f,
    val targetRollDeg: Float = 0f,
    val rollToleranceDeg: Float = 3f
) {
    val isFlatLay: Boolean
        get() = targetPitchDeg <= -75f
}

/**
 * Normalized `[0..1]` placement or gaze anchor rendered as a target circle with an optional label.
 */
data class GuideAnchor(
    val x: Float,
    val y: Float,
    val radius: Float = 0.035f,
    @StringRes val labelResId: Int = 0,
    val customLabel: String? = null,
    val isPrimary: Boolean = true
) {
    fun resolveLabel(context: Context): String? {
        return when {
            !customLabel.isNullOrBlank() -> customLabel
            labelResId != 0 -> context.getString(labelResId)
            else -> null
        }
    }
}

/**
 * Normalized `[0..1]` vector polyline or smoothed contour stroke.
 */
data class GuideStroke(
    val points: List<Pair<Float, Float>>,
    val closed: Boolean = false,
    val dashed: Boolean = false,
    val smooth: Boolean = false
)

/**
 * Configuration for user-imported reference image ("Onion Skin" / Sobel edge-trace) templates.
 */
data class ReferenceOverlayConfig(
    val imagePath: String,
    val edgeTracePath: String? = null,
    val edgeTraceEnabled: Boolean = true,
    val opacity: Float = 0.45f,
    val scale: Float = 1.0f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val imageWidth: Int = 0,
    val imageHeight: Int = 0
) {
    val aspectRatio: Float?
        get() = if (imageWidth > 0 && imageHeight > 0) {
            imageWidth.toFloat() / imageHeight.toFloat()
        } else {
            null
        }
}

/**
 * Immutable composition guide template domain model.
 * Orthogonal to [ScenePreset]: can be toggled independently in the viewfinder or optionally
 * referenced by a [ScenePreset] via `compositionTemplateId`.
 */
data class CompositionTemplate(
    val id: String,
    val isBuiltIn: Boolean = true,
    @StringRes val nameResId: Int = 0,
    val customName: String? = null,
    @StringRes val tipResId: Int = 0,
    val customTip: String? = null,
    val category: CompositionCategory = CompositionCategory.GEOMETRY,
    val overlayMode: CompositionOverlayMode = CompositionOverlayMode.GEOMETRIC_GRID,
    val geometryKind: GeometryKind? = null,
    val strokes: List<GuideStroke> = emptyList(),
    val anchors: List<GuideAnchor> = emptyList(),
    val recommendedLensTypes: List<LensType> = emptyList(),
    val angleGuidance: AngleGuidance? = null,
    val referenceConfig: ReferenceOverlayConfig? = null,
    val orientationPolicy: CompositionOrientationPolicy = CompositionOrientationPolicy.AUTO_ROTATE,
    val preserveAspectOnRotate: Boolean = true
) {
    val supportsMirror: Boolean
        get() = overlayMode == CompositionOverlayMode.VECTOR_GUIDE ||
            overlayMode == CompositionOverlayMode.REFERENCE_IMAGE ||
            geometryKind == GeometryKind.GOLDEN_SPIRAL ||
            geometryKind == GeometryKind.GOLDEN_TRIANGLE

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
