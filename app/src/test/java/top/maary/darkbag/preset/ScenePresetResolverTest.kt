package top.maary.darkbag.preset

import android.hardware.camera2.CameraCharacteristics
import android.util.Range
import android.util.Rational
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.models.PresetApplyScope
import top.maary.darkbag.utils.LensInfo
import top.maary.darkbag.utils.LensType

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class ScenePresetResolverTest {

    private fun sampleLenses(): List<LensInfo> = listOf(
        LensInfo(
            id = "0", physicalId = "2", sensorId = "0:2",
            name = "0.5x", focalLength = 1.9f, equivalentFocalLength = 13f,
            multiplier = 0.5f, type = LensType.ULTRA_WIDE, facing = CameraCharacteristics.LENS_FACING_BACK
        ),
        LensInfo(
            id = "0", physicalId = "0", sensorId = "0:0",
            name = "1x", focalLength = 6.8f, equivalentFocalLength = 24f,
            multiplier = 1.0f, type = LensType.WIDE, facing = CameraCharacteristics.LENS_FACING_BACK
        ),
        LensInfo(
            id = "0", physicalId = "3", sensorId = "0:3",
            name = "3x", focalLength = 19.0f, equivalentFocalLength = 70f,
            multiplier = 3.0f, type = LensType.TELE, facing = CameraCharacteristics.LENS_FACING_BACK
        ),
        LensInfo(
            id = "0", physicalId = "3-crop", sensorId = "0:3-virtual-tele-2x",
            name = "6x", focalLength = 19.0f, equivalentFocalLength = 140f,
            multiplier = 6.0f, type = LensType.TELE, facing = CameraCharacteristics.LENS_FACING_BACK,
            isZoomPreset = true, targetZoomRatio = 2.0f
        ),
        LensInfo(
            id = "1", physicalId = null, sensorId = "1",
            name = "1x", focalLength = 3.5f, equivalentFocalLength = 26f,
            multiplier = 1.0f, type = LensType.WIDE, facing = CameraCharacteristics.LENS_FACING_FRONT
        )
    )

    @Test
    fun evStopsToCompensationIndex_convertsAndClampsForDifferentSteps() {
        val oneThird = Rational(1, 3)
        val oneSixth = Rational(1, 6)
        val range = Range(-6, 6)

        assertEquals(-1, ScenePresetResolver.evStopsToCompensationIndex(-0.3f, oneThird, range))
        assertEquals(-2, ScenePresetResolver.evStopsToCompensationIndex(-0.7f, oneThird, range))
        assertEquals(2, ScenePresetResolver.evStopsToCompensationIndex(0.5f, oneThird, range))
        assertEquals(-4, ScenePresetResolver.evStopsToCompensationIndex(-0.7f, oneSixth, range))
        assertEquals(-6, ScenePresetResolver.evStopsToCompensationIndex(-3.0f, oneThird, range))
    }

    @Test
    fun compensationIndexToEvStops_andFormatting() {
        val oneThird = Rational(1, 3)
        assertEquals(-0.666f, ScenePresetResolver.compensationIndexToEvStops(-2, oneThird), 0.01f)
        assertEquals("-0.7", ScenePresetResolver.formatEvStops(-0.666f))
        assertEquals("0.0", ScenePresetResolver.formatEvStops(0.0f))
        assertEquals("+0.3", ScenePresetResolver.formatEvStops(0.333f))
    }

    @Test
    fun resolveTargetLens_selectsPreferredPhysicalLensOrFallsBackToWide() {
        val lenses = sampleLenses()

        val tele = ScenePresetResolver.resolveTargetLens(
            listOf(LensType.TELE), lenses, CameraCharacteristics.LENS_FACING_BACK
        )
        assertEquals("0:3", tele?.sensorId)

        val multi = ScenePresetResolver.resolveRecommendedLenses(
            listOf(LensType.WIDE, LensType.TELE), lenses, CameraCharacteristics.LENS_FACING_BACK
        )
        assertEquals(listOf("0:0", "0:3"), multi.map { it.sensorId })

        // Device without ultra-wide falls back to 1x WIDE
        val withoutUw = lenses.filter { it.type != LensType.ULTRA_WIDE }
        val fallback = ScenePresetResolver.resolveTargetLens(
            listOf(LensType.ULTRA_WIDE), withoutUw, CameraCharacteristics.LENS_FACING_BACK
        )
        assertEquals("0:0", fallback?.sensorId)
    }

    @Test
    fun resolveEffectiveRenderAdjustments_respectsScopeAndManualWbOverride() {
        val sunset = BuiltInScenePresets.findById("sunset_backlight")
        assertNotNull(sunset)

        // Color disabled -> null
        assertNull(
            ScenePresetResolver.resolveEffectiveRenderAdjustments(
                preset = sunset,
                scope = PresetApplyScope(applyColor = false)
            )
        )

        // Color enabled -> returns preset adjustments
        val base = ScenePresetResolver.resolveEffectiveRenderAdjustments(
            preset = sunset,
            scope = PresetApplyScope(applyColor = true)
        )
        assertNotNull(base)
        assertEquals(-0.55f, base!!.highlights, 0.001f)
        assertEquals(20f, base.wbTempOffset, 0.001f)

        // Manual WB override -> replaces WB fields while keeping tone curves
        val overridden = ScenePresetResolver.resolveEffectiveRenderAdjustments(
            preset = sunset,
            scope = PresetApplyScope(applyColor = true),
            manualWbMode = 2,
            manualWbTempK = 4200f
        )
        assertEquals(2, overridden!!.wbMode)
        assertEquals(0f, overridden.wbTempOffset, 0.001f)
        assertEquals(4200f, overridden.wbManualTempK, 0.001f)
        assertEquals(-0.55f, overridden.highlights, 0.001f)
    }

    @Test
    fun builtInPresets_containsAll13CheatSheetScenes() {
        assertEquals(13, BuiltInScenePresets.ALL.size)
        assertEquals(13, BuiltInScenePresets.ALL.map { it.id }.distinct().size)
    }
}
