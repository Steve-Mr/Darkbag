package top.maary.darkbag.composition

import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.maary.darkbag.models.CompositionOrientationPolicy

class CompositionOrientationResolverTest {

    @Test
    fun autoRotate_mapsAllPhysicalOrientationsExactly() {
        val r0 = CompositionOrientationResolver.resolve(CompositionOrientationPolicy.AUTO_ROTATE, 0)
        assertEquals(0, r0.overlayRotationDegrees)
        assertEquals(Surface.ROTATION_0, r0.imuSurfaceRotation)
        assertFalse(r0.isOrientationMismatch)
        assertNull(r0.suggestedOrientation)

        val r90 = CompositionOrientationResolver.resolve(CompositionOrientationPolicy.AUTO_ROTATE, 90)
        assertEquals(270, r90.overlayRotationDegrees)
        assertEquals(Surface.ROTATION_270, r90.imuSurfaceRotation)
        assertFalse(r90.isOrientationMismatch)

        val r180 = CompositionOrientationResolver.resolve(CompositionOrientationPolicy.AUTO_ROTATE, 180)
        assertEquals(180, r180.overlayRotationDegrees)
        assertEquals(Surface.ROTATION_180, r180.imuSurfaceRotation)
        assertFalse(r180.isOrientationMismatch)

        val r270 = CompositionOrientationResolver.resolve(CompositionOrientationPolicy.AUTO_ROTATE, 270)
        assertEquals(90, r270.overlayRotationDegrees)
        assertEquals(Surface.ROTATION_90, r270.imuSurfaceRotation)
        assertFalse(r270.isOrientationMismatch)
    }

    @Test
    fun portraitOnly_flipsUpsideDownAndLocksWithMismatchInLandscape() {
        val upright = CompositionOrientationResolver.resolve(CompositionOrientationPolicy.PORTRAIT_ONLY, 0)
        assertEquals(0, upright.overlayRotationDegrees)
        assertFalse(upright.isOrientationMismatch)

        // Per user decision: portrait-locked guides rotate 180° when phone is upside down
        val inverted = CompositionOrientationResolver.resolve(CompositionOrientationPolicy.PORTRAIT_ONLY, 180)
        assertEquals(180, inverted.overlayRotationDegrees)
        assertEquals(Surface.ROTATION_180, inverted.imuSurfaceRotation)
        assertFalse(inverted.isOrientationMismatch)

        val landFromUpright = CompositionOrientationResolver.resolve(
            CompositionOrientationPolicy.PORTRAIT_ONLY,
            deviceOrientationDegrees = 90,
            lastResolvedRotation = 0
        )
        assertEquals(0, landFromUpright.overlayRotationDegrees)
        assertEquals(Surface.ROTATION_0, landFromUpright.imuSurfaceRotation)
        assertTrue(landFromUpright.isOrientationMismatch)
        assertEquals(CompositionOrientationResolver.SuggestedOrientation.PORTRAIT, landFromUpright.suggestedOrientation)

        val landFromInverted = CompositionOrientationResolver.resolve(
            CompositionOrientationPolicy.PORTRAIT_ONLY,
            deviceOrientationDegrees = 270,
            lastResolvedRotation = 180
        )
        assertEquals(180, landFromInverted.overlayRotationDegrees)
        assertEquals(Surface.ROTATION_180, landFromInverted.imuSurfaceRotation)
        assertTrue(landFromInverted.isOrientationMismatch)
    }

    @Test
    fun landscapeOnly_matchesLandscapeAndLocksWithMismatchInPortrait() {
        val cwLand = CompositionOrientationResolver.resolve(CompositionOrientationPolicy.LANDSCAPE_ONLY, 90)
        assertEquals(270, cwLand.overlayRotationDegrees)
        assertEquals(Surface.ROTATION_270, cwLand.imuSurfaceRotation)
        assertFalse(cwLand.isOrientationMismatch)

        val ccwLand = CompositionOrientationResolver.resolve(CompositionOrientationPolicy.LANDSCAPE_ONLY, 270)
        assertEquals(90, ccwLand.overlayRotationDegrees)
        assertEquals(Surface.ROTATION_90, ccwLand.imuSurfaceRotation)
        assertFalse(ccwLand.isOrientationMismatch)

        val port = CompositionOrientationResolver.resolve(
            CompositionOrientationPolicy.LANDSCAPE_ONLY,
            deviceOrientationDegrees = 0,
            lastResolvedRotation = 270
        )
        assertEquals(270, port.overlayRotationDegrees)
        assertTrue(port.isOrientationMismatch)
        assertEquals(CompositionOrientationResolver.SuggestedOrientation.LANDSCAPE, port.suggestedOrientation)
    }

    @Test
    fun matchReferenceAspect_selectsPolicyFromBitmapRatio() {
        val landInPortrait = CompositionOrientationResolver.resolve(
            CompositionOrientationPolicy.MATCH_REFERENCE_ASPECT,
            deviceOrientationDegrees = 0,
            referenceAspectRatio = 1.5f
        )
        assertTrue(landInPortrait.isOrientationMismatch)
        assertEquals(CompositionOrientationResolver.SuggestedOrientation.LANDSCAPE, landInPortrait.suggestedOrientation)

        val portInLandscape = CompositionOrientationResolver.resolve(
            CompositionOrientationPolicy.MATCH_REFERENCE_ASPECT,
            deviceOrientationDegrees = 90,
            referenceAspectRatio = 0.67f
        )
        assertTrue(portInLandscape.isOrientationMismatch)
        assertEquals(CompositionOrientationResolver.SuggestedOrientation.PORTRAIT, portInLandscape.suggestedOrientation)

        val squareInAny = CompositionOrientationResolver.resolve(
            CompositionOrientationPolicy.MATCH_REFERENCE_ASPECT,
            deviceOrientationDegrees = 90,
            referenceAspectRatio = 1.0f
        )
        assertFalse(squareInAny.isOrientationMismatch)
        assertEquals(270, squareInAny.overlayRotationDegrees)
    }

    @Test
    fun builtInTemplates_matchOptionAOrientationPolicies() {
        assertEquals(
            CompositionOrientationPolicy.PORTRAIT_ONLY,
            BuiltInCompositionTemplates.findById("portrait_full_standing")?.orientationPolicy
        )
        assertEquals(
            CompositionOrientationPolicy.PORTRAIT_ONLY,
            BuiltInCompositionTemplates.findById("arch_low_angle")?.orientationPolicy
        )
        assertEquals(
            CompositionOrientationPolicy.AUTO_ROTATE,
            BuiltInCompositionTemplates.findById("arch_corridor_symmetry")?.orientationPolicy
        )
        assertFalse(BuiltInCompositionTemplates.findById("arch_corridor_symmetry")!!.preserveAspectOnRotate)
        assertFalse(BuiltInCompositionTemplates.findById("still_minimal_negative")!!.preserveAspectOnRotate)
        assertTrue(BuiltInCompositionTemplates.findById("food_flatlay_90")!!.preserveAspectOnRotate)
    }

    @Test
    fun resolveEffectivePolicy_resolvesMatchReferenceAspect() {
        assertEquals(
            CompositionOrientationPolicy.LANDSCAPE_ONLY,
            CompositionOrientationResolver.resolveEffectivePolicy(
                CompositionOrientationPolicy.MATCH_REFERENCE_ASPECT,
                referenceAspectRatio = 16f / 9f
            )
        )
        assertEquals(
            CompositionOrientationPolicy.PORTRAIT_ONLY,
            CompositionOrientationResolver.resolveEffectivePolicy(
                CompositionOrientationPolicy.MATCH_REFERENCE_ASPECT,
                referenceAspectRatio = 3f / 4f
            )
        )
        assertEquals(
            CompositionOrientationPolicy.AUTO_ROTATE,
            CompositionOrientationResolver.resolveEffectivePolicy(
                CompositionOrientationPolicy.MATCH_REFERENCE_ASPECT,
                referenceAspectRatio = 1f
            )
        )
        assertEquals(
            CompositionOrientationPolicy.AUTO_ROTATE,
            CompositionOrientationResolver.resolveEffectivePolicy(
                CompositionOrientationPolicy.MATCH_REFERENCE_ASPECT,
                referenceAspectRatio = null
            )
        )
        assertEquals(
            CompositionOrientationPolicy.PORTRAIT_ONLY,
            CompositionOrientationResolver.resolveEffectivePolicy(
                CompositionOrientationPolicy.PORTRAIT_ONLY,
                referenceAspectRatio = 16f / 9f
            )
        )
    }
}
