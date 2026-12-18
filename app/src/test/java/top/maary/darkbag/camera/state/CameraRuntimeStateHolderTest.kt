package top.maary.darkbag.camera.state

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.params.MeteringRectangle
import android.util.Range
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.models.BasicAdjustments
import top.maary.darkbag.models.ColorLook
import top.maary.darkbag.models.FilmRecipe
import top.maary.darkbag.models.FilmStock
import top.maary.darkbag.models.PresetApplyScope
import top.maary.darkbag.models.ScenePreset
import top.maary.darkbag.processor.HdrPlusStreamingBurst
import top.maary.darkbag.repository.DarkbagPreferences
import java.nio.ByteBuffer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CameraRuntimeStateHolderTest {

    @Test
    fun testDefaultStateAndDerivedFlags() {
        val state = CameraRuntimeStateHolder()

        assertEquals(CameraCharacteristics.LENS_FACING_BACK, state.lensFacing)
        assertFalse(state.isManualExposure)
        assertFalse(state.hasAnyManualOverride)
        assertFalse(state.hasFocusMeteringLock)
        assertFalse(state.isProcessing)
    }

    @Test
    fun testManualOverridesAndMeteringFlags() {
        val state = CameraRuntimeStateHolder()

        state.isManualIso = true
        assertTrue(state.isManualExposure)
        assertTrue(state.hasAnyManualOverride)

        state.isManualIso = false
        state.isManualShutter = true
        assertTrue(state.isManualExposure)
        assertTrue(state.hasAnyManualOverride)

        state.isManualShutter = false
        state.currentEvIndex = 2
        assertFalse(state.isManualExposure)
        assertTrue(state.hasAnyManualOverride)

        val rect = MeteringRectangle(10, 10, 50, 50, MeteringRectangle.METERING_WEIGHT_MAX)
        state.focusMeteringRegion = rect
        state.exposureMeteringRegion = rect
        assertTrue(state.hasFocusMeteringLock)

        assertTrue(state.clearMeteringRegions())
        assertFalse(state.hasFocusMeteringLock)
        assertNull(state.focusMeteringRegion)
        assertNull(state.exposureMeteringRegion)
        assertFalse(state.clearMeteringRegions())
    }

    @Test
    fun testApplyCharacteristics_clampsManualIsoAndExposure() {
        val state = CameraRuntimeStateHolder()
        state.currentIso = 50000
        state.currentExposureTime = 1_000L

        state.applyCharacteristics(
            isoRange = Range(100, 6400),
            exposureTimeRange = Range(100_000L, 1_000_000_000L),
            minFocusDistance = 10f,
            evRange = Range(-6, 6),
            isRawSupported = true,
            isOisSupported = true,
            isHdrOisEnabledPref = false,
            previewToneMapStrategy = top.maary.darkbag.camera.session.PreviewToneMapStrategy.FAST_INVERSE_ISP
        )

        assertEquals(6400, state.currentIso)
        assertEquals(100_000L, state.currentExposureTime)
        assertEquals(10f, state.minFocusDistance, 0.001f)
        assertTrue(state.isRawSupported)
        assertTrue(state.isOisSupported)
        assertFalse(state.isHdrOisEnabledPref)
    }

    @Test
    fun testIsProcessing_reflectsBurstAndVideoSaving() {
        val state = CameraRuntimeStateHolder()
        assertFalse(state.isProcessing)

        state.isBurstActive = true
        assertTrue(state.isProcessing)

        state.isBurstActive = false
        state.isVideoSaving = true
        assertTrue(state.isProcessing)

        state.isVideoSaving = false
        assertFalse(state.isProcessing)
    }

    @Test
    fun testAbortStreamingBurst_clearsHelperSafelyForNullAndNonNull() {
        val state = CameraRuntimeStateHolder()

        assertNull(state.hdrPlusStreamingBurstHelper)
        state.abortStreamingBurst()
        assertNull(state.hdrPlusStreamingBurstHelper)

        val helper = HdrPlusStreamingBurst(
            sessionHandle = 0L,
            frameCount = 1,
            onBurstComplete = {}
        )
        state.hdrPlusStreamingBurstHelper = helper

        state.abortStreamingBurst()
        assertNull(state.hdrPlusStreamingBurstHelper)
        assertFalse(helper.addFrame(ByteBuffer.allocate(16), 2, 2, 4, 1, 0L, 0L, 0))

        // Idempotent when called again after already cleared
        state.abortStreamingBurst()
        assertNull(state.hdrPlusStreamingBurstHelper)
    }

    @Test
    fun presetColorIsOverriddenAsOneLookWhileToneAndWbRemainIndependent() {
        val state = CameraRuntimeStateHolder()
        val film = FilmRecipe(stock = FilmStock.SOFT, exposureEv = 0.25f)
        val adjustments = BasicAdjustments(contrast = 0.2f, wbTempOffset = 12f)
        state.activeScenePreset = ScenePreset(
            id = "film", colorEngineMode = 1, filmRecipe = film, renderAdjustments = adjustments
        )
        val prefs = DarkbagPreferences(targetLog = "V-Log", activeLut = "global.cube", colorEngineMode = 3)
        assertEquals(ColorLook.ModernFilm(film), state.effectiveColorLook(prefs))

        state.isPresetLutOverridden = true
        assertEquals(ColorLook.LogLut("V-Log", "global.cube"), state.effectiveColorLook(prefs))
        assertEquals(3, state.effectiveColorEngineMode(prefs.colorEngineMode))
        assertEquals(ColorLook.Standard(0), state.effectiveColorLook(DarkbagPreferences(colorEngineMode = 0)))
        assertEquals(adjustments, state.effectivePresetAdjustments())
        assertEquals(12f, state.effectiveWbTempOffset(), 0f)

        state.isPresetLutOverridden = false
        state.presetApplyScope = PresetApplyScope(applyColor = false)
        assertEquals(ColorLook.LogLut("V-Log", "global.cube"), state.effectiveColorLook(prefs))
        assertNull(state.effectivePresetAdjustments())
    }

    @Test
    fun toneOnlyPresetInheritsLookAndLegacyLogLutOverridesKeepTheirEngine() {
        val state = CameraRuntimeStateHolder()
        val filmPrefs = DarkbagPreferences(filmModeEnabled = true, filmStockIndex = FilmStock.WARM.index)
        state.activeScenePreset = ScenePreset(id = "tone")
        assertEquals(ColorLook.ModernFilm(filmPrefs.toFilmRecipe()), state.effectiveColorLook(filmPrefs))

        state.activeScenePreset = ScenePreset(id = "engine", colorEngineMode = 1)
        assertEquals(ColorLook.Standard(1), state.effectiveColorLook(filmPrefs))
        state.activeScenePreset = ScenePreset(id = "lut", colorEngineMode = 0, lut = "local.cube")
        assertEquals(ColorLook.LogLut(lutFileName = "local.cube"), state.effectiveColorLook(filmPrefs))
        val global = DarkbagPreferences(targetLog = "F-Log2", activeLut = "global.cube")
        assertEquals(ColorLook.LogLut("F-Log2", "local.cube"), state.effectiveColorLook(global))
        assertEquals(0, state.effectiveColorEngineMode(global.colorEngineMode))
    }

    @Test
    fun testScenePresetTwoLayerResolution_doesNotTriggerHasAnyManualOverride() {
        val state = CameraRuntimeStateHolder()
        state.evRange = Range(-6, 6)
        state.aeCompensationStep = android.util.Rational(1, 3)

        val sunset = top.maary.darkbag.preset.BuiltInScenePresets.findById("sunset_backlight")!!
        state.activeScenePreset = sunset

        // Layer 1 preset active -> does NOT count as manual override
        assertFalse(state.hasAnyManualOverride)
        assertFalse(state.hasPresetManualOverride)
        assertEquals(-2, state.effectiveEvIndex())
        assertEquals(20f, state.effectiveWbTempOffset(), 0.001f)
        assertEquals(-0.55f, state.effectivePresetAdjustments()!!.highlights, 0.001f)
        assertTrue(state.effectiveSaveRaw(top.maary.darkbag.repository.DarkbagPreferences(saveRaw = false), hasExplicitSaveRawKey = true))

        // Layer 2 manual override -> wins over Layer 1 and sets hasPresetManualOverride
        state.currentEvIndex = -3
        assertTrue(state.hasAnyManualOverride)
        assertTrue(state.hasPresetManualOverride)
        assertEquals(-3, state.effectiveEvIndex())

        // Clearing preset restores clean state
        state.activeScenePreset = null
        state.currentEvIndex = 0
        assertFalse(state.hasAnyManualOverride)
        assertEquals(0, state.effectiveEvIndex())
        assertNull(state.effectivePresetAdjustments())

        // Custom preset with manual WB (wbMode = 2, wbManualTempK = 4200f)
        val customManualWbPreset = top.maary.darkbag.models.ScenePreset(
            id = "custom_wb",
            isBuiltIn = false,
            customName = "Tungsten",
            renderAdjustments = top.maary.darkbag.models.BasicAdjustments(
                wbMode = 2,
                wbManualTempK = 4200f
            )
        )
        state.isManualWb = false
        state.manualWbTempK = 5500
        state.activeScenePreset = customManualWbPreset
        assertEquals(2, state.effectiveWbMode(1))
        assertEquals(4200f, state.effectiveWbManualTempK(), 0.001f)
        state.isManualWb = true
        state.manualWbTempK = 6500
        assertEquals(6500f, state.effectiveWbManualTempK(), 0.001f)

        // Preset HDR+ burst count & underexposure mode overrides
        val nightPreset = top.maary.darkbag.models.ScenePreset(
            id = "hdr_override",
            isBuiltIn = false,
            customName = "Night Override",
            captureConfig = top.maary.darkbag.models.ScenePresetCaptureConfig(
                hdrBurstCount = 7,
                hdrUnderexposureMode = "-1 EV"
            )
        )
        state.activeScenePreset = nightPreset
        assertEquals(7, state.effectiveHdrBurstCount(5))
        assertEquals("-1 EV", state.effectiveHdrUnderexposureMode("Dynamic (Experimental)"))
    }
}
