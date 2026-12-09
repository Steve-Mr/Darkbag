package top.maary.darkbag.pipeline.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import top.maary.darkbag.models.EditConfig

@RunWith(RobolectricTestRunner::class)
class DigitalFilmParamsTest {

    @Test
    fun defaultAndNeutralLutBaseMatchCalibratedConstants() {
        val def = DigitalFilmParams.DEFAULT
        assertEquals(DigitalFilmParams.PRESET_DEFAULT, def.presetId)
        assertEquals(0.42f, def.density, 1e-5f)
        assertEquals(0.34f, def.separation, 1e-5f)
        assertEquals(0.16f, def.contrast, 1e-5f)
        assertEquals(0.35f, def.toe, 1e-5f)
        assertEquals(0.50f, def.shoulder, 1e-5f)
        assertEquals(0.16f, def.glow, 1e-5f)
        assertEquals(0.05f, def.halation, 1e-5f)
        assertEquals(0.10f, def.grain, 1e-5f)
        assertFalse(def.mono)

        val lutBase = DigitalFilmParams.NEUTRAL_LUT_BASE
        assertEquals(DigitalFilmParams.PRESET_NEUTRAL_LUT_BASE, lutBase.presetId)
        assertEquals(0.12f, lutBase.density, 1e-5f)
        assertEquals(0.62f, lutBase.shoulder, 1e-5f)
        assertEquals(0.0f, lutBase.grain, 1e-5f)
    }

    @Test
    fun floatArrayRoundTripPreservesAllFourteenParameters() {
        val custom = DigitalFilmParams(
            presetId = "nocturne",
            density = 0.58f,
            separation = 0.45f,
            contrast = 0.25f,
            toe = 0.55f,
            shoulder = 0.60f,
            glow = 0.35f,
            halation = 0.55f,
            grain = 0.24f,
            shadowBalance = -0.22f,
            highlightBalance = 0.20f,
            mono = true,
            monoWeightR = 0.40f,
            monoWeightG = 0.48f,
            monoWeightB = 0.12f
        )

        val arr = custom.toFloatArray()
        assertEquals(DigitalFilmParams.FLOAT_ARRAY_SIZE, arr.size)

        val restored = DigitalFilmParams.fromFloatArray(arr, presetId = "nocturne")
        assertEquals(custom, restored)
    }

    @Test
    fun jsonRoundTripAndNullHandling() {
        assertNull(DigitalFilmParams.fromJson(null))

        val original = DigitalFilmParams(
            presetId = "air",
            density = 0.18f,
            separation = 0.20f,
            contrast = -0.10f,
            toe = 0.08f,
            shoulder = 0.72f,
            glow = 0.52f,
            halation = 0.08f,
            grain = 0.14f,
            shadowBalance = 0.06f,
            highlightBalance = 0.16f,
            mono = false
        )

        val restored = DigitalFilmParams.fromJson(original.toJson())
        assertEquals(original, restored)
    }

    @Test
    fun clampedBoundsOutOfRangeValues() {
        val extreme = DigitalFilmParams(
            density = 2.0f,
            separation = -1.0f,
            contrast = -2.0f,
            toe = 3.0f,
            shoulder = -0.5f,
            glow = 5.0f,
            halation = -0.2f,
            grain = 1.5f,
            shadowBalance = -4.0f,
            highlightBalance = 4.0f
        ).clamped()

        assertEquals(1.0f, extreme.density, 1e-5f)
        assertEquals(0.0f, extreme.separation, 1e-5f)
        assertEquals(-0.5f, extreme.contrast, 1e-5f)
        assertEquals(1.0f, extreme.toe, 1e-5f)
        assertEquals(0.0f, extreme.shoulder, 1e-5f)
        assertEquals(1.0f, extreme.glow, 1e-5f)
        assertEquals(0.0f, extreme.halation, 1e-5f)
        assertEquals(1.0f, extreme.grain, 1e-5f)
        assertEquals(-1.0f, extreme.shadowBalance, 1e-5f)
        assertEquals(1.0f, extreme.highlightBalance, 1e-5f)
    }

    @Test
    fun renderRecipeAndEditConfigHoldDigitalFilmIndependently() {
        val recipe = RenderRecipe()
        assertEquals(4, recipe.colorEngineMode)
        assertNull(recipe.digitalFilmParams)

        val perImageEdit = EditConfig(
            colorEngineMode = 4,
            digitalFilmParams = DigitalFilmParams.DEFAULT.copy(grain = 0.25f)
        )
        assertEquals(4, perImageEdit.colorEngineMode)
        assertTrue(perImageEdit.digitalFilmParams?.grain == 0.25f)
    }

    @Test
    fun resolveNativeColorEngineModeAndCatalogContract() {
        assertEquals(4, DigitalFilmParams.resolveNativeColorEngineMode(true))
        assertEquals(5, DigitalFilmParams.resolveNativeColorEngineMode(false))

        val styles = DigitalFilmCatalog.builtInStyles()
        assertEquals(5, styles.size)
        assertEquals(
            listOf(
                DigitalFilmParams.PRESET_DEFAULT,
                DigitalFilmParams.PRESET_NEUTRAL,
                DigitalFilmParams.PRESET_AIR,
                DigitalFilmParams.PRESET_NOCTURNE,
                DigitalFilmParams.PRESET_SILVER_MONO
            ),
            styles.map { it.id }
        )
        assertEquals(DigitalFilmParams.PRESET_DEFAULT, DigitalFilmCatalog.findById(null).id)
        assertEquals(DigitalFilmParams.DEFAULT, DigitalFilmCatalog.findById("unknown").params)

        // Verify calibrated properties and 14-float round-trip for every Milestone 2 preset
        assertTrue(DigitalFilmParams.SILVER_MONO.mono)
        assertEquals(0.34f, DigitalFilmParams.SILVER_MONO.monoWeightR, 1e-5f)
        assertEquals(0.55f, DigitalFilmParams.NOCTURNE.halation, 1e-5f)
        assertEquals(-0.22f, DigitalFilmParams.NOCTURNE.shadowBalance, 1e-5f)
        assertEquals(0.52f, DigitalFilmParams.AIR.glow, 1e-5f)
        assertEquals(0.72f, DigitalFilmParams.AIR.shoulder, 1e-5f)

        styles.forEach { item ->
            val restored = DigitalFilmParams.fromFloatArray(item.params.toFloatArray(), presetId = item.id)
            assertEquals(item.params, restored)
        }
    }
}
