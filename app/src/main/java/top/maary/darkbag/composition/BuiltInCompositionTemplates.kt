package top.maary.darkbag.composition

import top.maary.darkbag.R
import top.maary.darkbag.models.AngleGuidance
import top.maary.darkbag.models.CompositionCategory
import top.maary.darkbag.models.CompositionOrientationPolicy
import top.maary.darkbag.models.CompositionOverlayMode
import top.maary.darkbag.models.CompositionTemplate
import top.maary.darkbag.models.GeometryKind
import top.maary.darkbag.models.GuideAnchor
import top.maary.darkbag.models.GuideStroke
import top.maary.darkbag.utils.LensType
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Curated library of 16 built-in composition templates spanning parametric geometry grids,
 * minimalist portrait posing guides, tabletop/food placement guides, and architectural framing.
 */
object BuiltInCompositionTemplates {

    private fun ellipsePoints(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        steps: Int = 20
    ): List<Pair<Float, Float>> {
        return (0 until steps).map { i ->
            val a = (2.0 * PI * i / steps).toFloat()
            (cx + cos(a) * rx) to (cy + sin(a) * ry)
        }
    }

    val ALL: List<CompositionTemplate> = listOf(
        // =====================================================================
        // Geometry (6)
        // =====================================================================
        CompositionTemplate(
            id = "thirds",
            nameResId = R.string.composition_name_thirds,
            tipResId = R.string.composition_tip_thirds,
            category = CompositionCategory.GEOMETRY,
            overlayMode = CompositionOverlayMode.GEOMETRIC_GRID,
            geometryKind = GeometryKind.RULE_OF_THIRDS
        ),
        CompositionTemplate(
            id = "golden_spiral",
            nameResId = R.string.composition_name_golden_spiral,
            tipResId = R.string.composition_tip_golden_spiral,
            category = CompositionCategory.GEOMETRY,
            overlayMode = CompositionOverlayMode.GEOMETRIC_GRID,
            geometryKind = GeometryKind.GOLDEN_SPIRAL
        ),
        CompositionTemplate(
            id = "golden_triangle",
            nameResId = R.string.composition_name_golden_triangle,
            tipResId = R.string.composition_tip_golden_triangle,
            category = CompositionCategory.GEOMETRY,
            overlayMode = CompositionOverlayMode.GEOMETRIC_GRID,
            geometryKind = GeometryKind.GOLDEN_TRIANGLE
        ),
        CompositionTemplate(
            id = "center_symmetry",
            nameResId = R.string.composition_name_center_symmetry,
            tipResId = R.string.composition_tip_center_symmetry,
            category = CompositionCategory.GEOMETRY,
            overlayMode = CompositionOverlayMode.GEOMETRIC_GRID,
            geometryKind = GeometryKind.CENTER_SYMMETRY,
            angleGuidance = AngleGuidance(targetPitchDeg = 0f, toleranceDeg = 5f, targetRollDeg = 0f, rollToleranceDeg = 2.5f)
        ),
        CompositionTemplate(
            id = "diagonals",
            nameResId = R.string.composition_name_diagonals,
            tipResId = R.string.composition_tip_diagonals,
            category = CompositionCategory.GEOMETRY,
            overlayMode = CompositionOverlayMode.GEOMETRIC_GRID,
            geometryKind = GeometryKind.DIAGONALS
        ),
        CompositionTemplate(
            id = "horizon_third",
            nameResId = R.string.composition_name_horizon_third,
            tipResId = R.string.composition_tip_horizon_third,
            category = CompositionCategory.GEOMETRY,
            overlayMode = CompositionOverlayMode.GEOMETRIC_GRID,
            geometryKind = GeometryKind.HORIZON_LOWER_THIRD,
            angleGuidance = AngleGuidance(targetPitchDeg = 0f, toleranceDeg = 5f, targetRollDeg = 0f, rollToleranceDeg = 2.5f)
        ),

        // =====================================================================
        // Portrait & Posing (5)
        // =====================================================================
        CompositionTemplate(
            id = "portrait_full_standing",
            nameResId = R.string.composition_name_portrait_full_standing,
            tipResId = R.string.composition_tip_portrait_full_standing,
            category = CompositionCategory.PORTRAIT,
            overlayMode = CompositionOverlayMode.VECTOR_GUIDE,
            recommendedLensTypes = listOf(LensType.WIDE, LensType.TELE),
            angleGuidance = AngleGuidance(targetPitchDeg = 8f, toleranceDeg = 6f, targetRollDeg = 0f, rollToleranceDeg = 3f),
            orientationPolicy = CompositionOrientationPolicy.PORTRAIT_ONLY,
            strokes = listOf(
                // Head contour
                GuideStroke(ellipsePoints(0.50f, 0.25f, 0.055f, 0.048f), closed = true, smooth = true),
                // Shoulders & torso contour
                GuideStroke(
                    listOf(0.41f to 0.34f, 0.50f to 0.32f, 0.59f to 0.34f, 0.57f to 0.54f, 0.43f to 0.54f),
                    closed = true,
                    smooth = true
                ),
                // Left relaxed arm
                GuideStroke(listOf(0.41f to 0.35f, 0.36f to 0.46f, 0.39f to 0.55f), smooth = true),
                // Right arm slightly bent
                GuideStroke(listOf(0.59f to 0.35f, 0.65f to 0.44f, 0.58f to 0.50f), smooth = true),
                // Standing leg (straight)
                GuideStroke(listOf(0.45f to 0.54f, 0.44f to 0.72f, 0.45f to 0.89f), smooth = true),
                // Contrapposto stepped leg
                GuideStroke(listOf(0.55f to 0.54f, 0.58f to 0.71f, 0.61f to 0.88f), smooth = true),
                // Ground reference line
                GuideStroke(listOf(0.24f to 0.90f, 0.76f to 0.90f), dashed = true)
            ),
            anchors = listOf(
                GuideAnchor(0.50f, 0.25f, radius = 0.025f, isPrimary = true)
            )
        ),
        CompositionTemplate(
            id = "portrait_half_rule",
            nameResId = R.string.composition_name_portrait_half_rule,
            tipResId = R.string.composition_tip_portrait_half_rule,
            category = CompositionCategory.PORTRAIT,
            overlayMode = CompositionOverlayMode.VECTOR_GUIDE,
            recommendedLensTypes = listOf(LensType.TELE),
            angleGuidance = AngleGuidance(targetPitchDeg = 0f, toleranceDeg = 7f, targetRollDeg = 0f, rollToleranceDeg = 3f),
            strokes = listOf(
                // Subtle rule-of-thirds vertical reference on left
                GuideStroke(listOf(0.35f to 0.08f, 0.35f to 0.94f), dashed = true),
                // Head contour on left third
                GuideStroke(ellipsePoints(0.36f, 0.30f, 0.085f, 0.072f), closed = true, smooth = true),
                // Shoulders & upper body turned slightly right
                GuideStroke(
                    listOf(0.18f to 0.54f, 0.26f to 0.43f, 0.36f to 0.40f, 0.49f to 0.45f, 0.56f to 0.58f, 0.52f to 0.92f, 0.20f to 0.92f),
                    smooth = true
                ),
                // Looking-space directional arrow cue
                GuideStroke(listOf(0.49f to 0.30f, 0.66f to 0.30f), dashed = true),
                GuideStroke(listOf(0.62f to 0.27f, 0.66f to 0.30f, 0.62f to 0.33f))
            ),
            anchors = listOf(
                GuideAnchor(0.39f, 0.29f, radius = 0.028f, isPrimary = true)
            )
        ),
        CompositionTemplate(
            id = "portrait_closeup_eye",
            nameResId = R.string.composition_name_portrait_closeup_eye,
            tipResId = R.string.composition_tip_portrait_closeup_eye,
            category = CompositionCategory.PORTRAIT,
            overlayMode = CompositionOverlayMode.VECTOR_GUIDE,
            recommendedLensTypes = listOf(LensType.TELE),
            angleGuidance = AngleGuidance(targetPitchDeg = 0f, toleranceDeg = 7f, targetRollDeg = 0f, rollToleranceDeg = 3f),
            strokes = listOf(
                // Upper-third eye level reference line
                GuideStroke(listOf(0.08f to 0.33f, 0.92f to 0.33f), dashed = true),
                // Head oval framing
                GuideStroke(ellipsePoints(0.50f, 0.40f, 0.21f, 0.22f), closed = true, smooth = true),
                // Chin / neck & shoulder arc
                GuideStroke(listOf(0.41f to 0.60f, 0.40f to 0.71f, 0.16f to 0.88f), smooth = true),
                GuideStroke(listOf(0.59f to 0.60f, 0.60f to 0.71f, 0.84f to 0.88f), smooth = true)
            ),
            anchors = listOf(
                GuideAnchor(0.42f, 0.35f, radius = 0.032f, isPrimary = true),
                GuideAnchor(0.58f, 0.35f, radius = 0.032f, isPrimary = true)
            )
        ),
        CompositionTemplate(
            id = "portrait_cafe_seated",
            nameResId = R.string.composition_name_portrait_cafe_seated,
            tipResId = R.string.composition_tip_portrait_cafe_seated,
            category = CompositionCategory.PORTRAIT,
            overlayMode = CompositionOverlayMode.VECTOR_GUIDE,
            recommendedLensTypes = listOf(LensType.WIDE, LensType.TELE),
            angleGuidance = AngleGuidance(targetPitchDeg = -6f, toleranceDeg = 7f, targetRollDeg = 0f, rollToleranceDeg = 3f),
            strokes = listOf(
                // Head positioned slightly off-center right
                GuideStroke(ellipsePoints(0.58f, 0.31f, 0.07f, 0.06f), closed = true, smooth = true),
                // Seated upper torso leaning gently forward
                GuideStroke(
                    listOf(0.45f to 0.45f, 0.56f to 0.40f, 0.69f to 0.44f, 0.68f to 0.66f, 0.42f to 0.66f),
                    smooth = true
                ),
                // Resting forearm on tabletop
                GuideStroke(listOf(0.45f to 0.47f, 0.38f to 0.61f, 0.49f to 0.66f), smooth = true),
                // Foreground cafe table edge
                GuideStroke(listOf(0.08f to 0.67f, 0.92f to 0.67f), dashed = true),
                // Cup silhouette on left foreground
                GuideStroke(
                    listOf(0.24f to 0.64f, 0.32f to 0.64f, 0.31f to 0.72f, 0.25f to 0.72f),
                    closed = true
                )
            ),
            anchors = listOf(
                GuideAnchor(0.56f, 0.31f, radius = 0.025f, isPrimary = true),
                GuideAnchor(0.28f, 0.68f, radius = 0.048f, labelResId = R.string.composition_anchor_prop, isPrimary = false)
            )
        ),
        CompositionTemplate(
            id = "portrait_couple",
            nameResId = R.string.composition_name_portrait_couple,
            tipResId = R.string.composition_tip_portrait_couple,
            category = CompositionCategory.PORTRAIT,
            overlayMode = CompositionOverlayMode.VECTOR_GUIDE,
            recommendedLensTypes = listOf(LensType.WIDE),
            angleGuidance = AngleGuidance(targetPitchDeg = 0f, toleranceDeg = 7f, targetRollDeg = 0f, rollToleranceDeg = 3f),
            strokes = listOf(
                // Taller figure (left)
                GuideStroke(ellipsePoints(0.40f, 0.30f, 0.068f, 0.058f), closed = true, smooth = true),
                GuideStroke(
                    listOf(0.26f to 0.45f, 0.39f to 0.39f, 0.50f to 0.44f, 0.49f to 0.88f, 0.27f to 0.88f),
                    smooth = true
                ),
                // Slightly shorter staggered figure (right)
                GuideStroke(ellipsePoints(0.60f, 0.34f, 0.064f, 0.054f), closed = true, smooth = true),
                GuideStroke(
                    listOf(0.50f to 0.46f, 0.61f to 0.42f, 0.73f to 0.48f, 0.72f to 0.88f, 0.51f to 0.88f),
                    smooth = true
                ),
                // Center connection cue
                GuideStroke(listOf(0.46f to 0.31f, 0.54f to 0.33f), dashed = true)
            ),
            anchors = listOf(
                GuideAnchor(0.42f, 0.30f, radius = 0.024f, isPrimary = true),
                GuideAnchor(0.58f, 0.34f, radius = 0.024f, isPrimary = true)
            )
        ),

        // =====================================================================
        // Still Life & Food Placement (3)
        // =====================================================================
        CompositionTemplate(
            id = "food_flatlay_90",
            nameResId = R.string.composition_name_food_flatlay_90,
            tipResId = R.string.composition_tip_food_flatlay_90,
            category = CompositionCategory.STILL_LIFE,
            overlayMode = CompositionOverlayMode.VECTOR_GUIDE,
            recommendedLensTypes = listOf(LensType.WIDE),
            angleGuidance = AngleGuidance(targetPitchDeg = -90f, toleranceDeg = 6f, targetRollDeg = 0f, rollToleranceDeg = 5f),
            strokes = listOf(
                // Triangular balance connecting hero dish, side dish, and drink
                GuideStroke(listOf(0.38f to 0.60f, 0.70f to 0.28f, 0.72f to 0.72f), closed = true, dashed = true),
                // Hero plate outline
                GuideStroke(ellipsePoints(0.38f, 0.60f, 0.21f, 0.16f, steps = 28), closed = true, smooth = true),
                // Drink glass outline
                GuideStroke(ellipsePoints(0.70f, 0.28f, 0.10f, 0.075f, steps = 20), closed = true, smooth = true),
                // Side dish outline
                GuideStroke(ellipsePoints(0.72f, 0.72f, 0.12f, 0.09f, steps = 20), closed = true, smooth = true),
                // Cutlery accent lines
                GuideStroke(listOf(0.12f to 0.50f, 0.12f to 0.72f), dashed = true)
            ),
            anchors = listOf(
                GuideAnchor(0.38f, 0.60f, radius = 0.040f, labelResId = R.string.composition_anchor_hero, isPrimary = true),
                GuideAnchor(0.70f, 0.28f, radius = 0.030f, labelResId = R.string.composition_anchor_drink, isPrimary = false),
                GuideAnchor(0.72f, 0.72f, radius = 0.030f, labelResId = R.string.composition_anchor_side, isPrimary = false)
            )
        ),
        CompositionTemplate(
            id = "food_angle_45",
            nameResId = R.string.composition_name_food_angle_45,
            tipResId = R.string.composition_tip_food_angle_45,
            category = CompositionCategory.STILL_LIFE,
            overlayMode = CompositionOverlayMode.VECTOR_GUIDE,
            recommendedLensTypes = listOf(LensType.WIDE, LensType.TELE),
            angleGuidance = AngleGuidance(targetPitchDeg = -45f, toleranceDeg = 7f, targetRollDeg = 0f, rollToleranceDeg = 3f),
            strokes = listOf(
                // Table horizon line
                GuideStroke(listOf(0.06f to 0.36f, 0.94f to 0.36f), dashed = true),
                // Foreground hero plate ellipse
                GuideStroke(ellipsePoints(0.46f, 0.66f, 0.28f, 0.12f, steps = 28), closed = true, smooth = true),
                // Background depth prop (drink/bowl)
                GuideStroke(ellipsePoints(0.76f, 0.34f, 0.10f, 0.11f, steps = 20), closed = true, smooth = true, dashed = true)
            ),
            anchors = listOf(
                GuideAnchor(0.46f, 0.64f, radius = 0.042f, labelResId = R.string.composition_anchor_hero, isPrimary = true),
                GuideAnchor(0.76f, 0.34f, radius = 0.030f, labelResId = R.string.composition_anchor_prop, isPrimary = false)
            )
        ),
        CompositionTemplate(
            id = "still_minimal_negative",
            nameResId = R.string.composition_name_still_minimal_negative,
            tipResId = R.string.composition_tip_still_minimal_negative,
            category = CompositionCategory.STILL_LIFE,
            overlayMode = CompositionOverlayMode.VECTOR_GUIDE,
            recommendedLensTypes = listOf(LensType.WIDE, LensType.TELE),
            angleGuidance = AngleGuidance(targetPitchDeg = 0f, toleranceDeg = 7f, targetRollDeg = 0f, rollToleranceDeg = 3f),
            preserveAspectOnRotate = false,
            strokes = listOf(
                // Upper 2/3 breathing / negative space frame
                GuideStroke(listOf(0.10f to 0.10f, 0.90f to 0.10f, 0.90f to 0.62f, 0.10f to 0.62f), closed = true, dashed = true),
                // Lower-third subject resting box
                GuideStroke(listOf(0.32f to 0.64f, 0.68f to 0.64f, 0.68f to 0.88f, 0.32f to 0.88f), closed = true)
            ),
            anchors = listOf(
                GuideAnchor(0.50f, 0.76f, radius = 0.038f, labelResId = R.string.composition_anchor_subject, isPrimary = true)
            )
        ),

        // =====================================================================
        // Architecture & Street (2)
        // =====================================================================
        CompositionTemplate(
            id = "arch_corridor_symmetry",
            nameResId = R.string.composition_name_arch_corridor_symmetry,
            tipResId = R.string.composition_tip_arch_corridor_symmetry,
            category = CompositionCategory.ARCHITECTURE,
            overlayMode = CompositionOverlayMode.VECTOR_GUIDE,
            recommendedLensTypes = listOf(LensType.ULTRA_WIDE, LensType.WIDE),
            angleGuidance = AngleGuidance(targetPitchDeg = 0f, toleranceDeg = 4f, targetRollDeg = 0f, rollToleranceDeg = 2f),
            preserveAspectOnRotate = false,
            strokes = listOf(
                // Vertical plumb margins
                GuideStroke(listOf(0.14f to 0.06f, 0.14f to 0.94f), dashed = true),
                GuideStroke(listOf(0.86f to 0.06f, 0.86f to 0.94f), dashed = true),
                // Converging perspective rays to center vanishing point
                GuideStroke(listOf(0.02f to 0.06f, 0.50f to 0.48f)),
                GuideStroke(listOf(0.98f to 0.06f, 0.50f to 0.48f)),
                GuideStroke(listOf(0.02f to 0.94f, 0.50f to 0.48f)),
                GuideStroke(listOf(0.98f to 0.94f, 0.50f to 0.48f)),
                // Inner doorway / end-wall target frame
                GuideStroke(listOf(0.38f to 0.36f, 0.62f to 0.36f, 0.62f to 0.62f, 0.38f to 0.62f), closed = true, dashed = true)
            ),
            anchors = listOf(
                GuideAnchor(0.50f, 0.48f, radius = 0.028f, isPrimary = true)
            )
        ),
        CompositionTemplate(
            id = "arch_low_angle",
            nameResId = R.string.composition_name_arch_low_angle,
            tipResId = R.string.composition_tip_arch_low_angle,
            category = CompositionCategory.ARCHITECTURE,
            overlayMode = CompositionOverlayMode.VECTOR_GUIDE,
            recommendedLensTypes = listOf(LensType.ULTRA_WIDE),
            angleGuidance = AngleGuidance(targetPitchDeg = 18f, toleranceDeg = 7f, targetRollDeg = 0f, rollToleranceDeg = 3f),
            orientationPolicy = CompositionOrientationPolicy.PORTRAIT_ONLY,
            strokes = listOf(
                // Upward converging leading lines toward upper center
                GuideStroke(listOf(0.06f to 0.94f, 0.44f to 0.16f)),
                GuideStroke(listOf(0.94f to 0.94f, 0.56f to 0.16f)),
                GuideStroke(listOf(0.50f to 0.94f, 0.50f to 0.16f), dashed = true),
                // Base foreground anchor line
                GuideStroke(listOf(0.08f to 0.80f, 0.92f to 0.80f), dashed = true)
            ),
            anchors = listOf(
                GuideAnchor(0.50f, 0.18f, radius = 0.028f, isPrimary = true)
            )
        )
    )

    fun findById(id: String?): CompositionTemplate? {
        if (id.isNullOrBlank()) return null
        return ALL.firstOrNull { it.id == id }
    }
}
