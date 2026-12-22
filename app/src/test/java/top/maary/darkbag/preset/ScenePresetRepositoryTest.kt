package top.maary.darkbag.preset

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.models.BasicAdjustments
import top.maary.darkbag.models.PresetApplyScope
import top.maary.darkbag.models.ScenePreset
import top.maary.darkbag.models.ScenePresetCaptureConfig
import top.maary.darkbag.repository.ScenePresetRepository
import top.maary.darkbag.repository.SettingsRepository
import top.maary.darkbag.utils.LensType
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class ScenePresetRepositoryTest {

    private lateinit var context: Context
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var presetRepo: ScenePresetRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "presets").deleteRecursively()
        SettingsRepository.resetForTest(context)
        settingsRepo = SettingsRepository.getInstance(context)
        settingsRepo.awaitHydratedBlocking()
        presetRepo = ScenePresetRepository(context, settingsRepo)
    }

    @Test
    fun activePresetAndScope_persistAcrossInstances() {
        assertNull(presetRepo.getActivePreset())
        presetRepo.setActivePresetId("golden_hour")
        presetRepo.setApplyScope(PresetApplyScope(applyLens = false, applyExposureAndRaw = true, applyColor = false))
        settingsRepo.clearAllForTest()
        presetRepo.setActivePresetId("golden_hour")
        presetRepo.setApplyScope(PresetApplyScope(applyLens = false, applyExposureAndRaw = true, applyColor = false))

        val second = ScenePresetRepository(context, settingsRepo)
        assertEquals("golden_hour", second.getActivePreset()?.id)
        val scope = second.getApplyScope()
        assertFalse(scope.applyLens)
        assertTrue(scope.applyExposureAndRaw)
        assertFalse(scope.applyColor)
    }

    @Test
    fun saveAndDeleteCustomPreset_roundTripsJson() {
        val custom = ScenePreset(
            id = "custom_1",
            isBuiltIn = false,
            customName = "Evening Film",
            customTip = "Soft highlights",
            captureConfig = ScenePresetCaptureConfig(
                preferredLensTypes = listOf(LensType.TELE),
                evStops = -0.3f,
                saveRaw = true
            ),
            renderAdjustments = BasicAdjustments(
                contrast = 0.12f,
                highlights = -0.35f,
                shadows = 0.25f,
                wbMode = 1,
                wbTempOffset = 14f
            ),
            lut = "Portra400.cube"
        )

        presetRepo.saveCustomPreset(custom)
        presetRepo.setActivePresetId("custom_1")

        val reloaded = ScenePresetRepository(context, settingsRepo)
        val loaded = reloaded.getPresetById("custom_1")
        assertNotNull(loaded)
        assertEquals("Evening Film", loaded?.customName)
        assertEquals(listOf(LensType.TELE), loaded?.captureConfig?.preferredLensTypes)
        assertEquals(-0.35f, loaded?.renderAdjustments?.highlights ?: 0f, 0.001f)
        assertEquals("Portra400.cube", loaded?.lut)
        assertEquals(14, reloaded.getAllPresets().size)

        assertTrue(reloaded.deleteCustomPreset("custom_1"))
        assertNull(reloaded.getPresetById("custom_1"))
        assertNull(reloaded.getActivePreset())
    }

    @Test
    fun editInPlaceAndDuplicateBuiltIn_persistAllFields() {
        val builtIn = BuiltInScenePresets.ALL.first { it.id == "night_street" }
        val duplicated = presetRepo.duplicatePreset(
            source = builtIn,
            newName = "Night Street Custom",
            newTip = "Custom night recipe",
            newId = "custom_night"
        )
        assertFalse(duplicated.isBuiltIn)
        assertEquals(14, presetRepo.getAllPresets().size)

        val edited = duplicated.copy(
            customName = "Night Street V2",
            captureConfig = duplicated.captureConfig.copy(
                saveRaw = false,
                hdrBurstCount = 8,
                hdrUnderexposureMode = "-1 EV"
            ),
            colorEngineMode = 2,
            log = "S-Log3",
            lut = "CineStill.cube"
        )
        presetRepo.saveCustomPreset(edited)

        val reloaded = ScenePresetRepository(context, settingsRepo)
        assertEquals(14, reloaded.getAllPresets().size)
        val loaded = reloaded.getPresetById("custom_night")
        assertNotNull(loaded)
        assertEquals("Night Street V2", loaded?.customName)
        assertEquals(false, loaded?.captureConfig?.saveRaw)
        assertEquals(8, loaded?.captureConfig?.hdrBurstCount)
        assertEquals("-1 EV", loaded?.captureConfig?.hdrUnderexposureMode)
        assertEquals(2, loaded?.colorEngineMode)
        assertEquals("S-Log3", loaded?.log)
        assertEquals("CineStill.cube", loaded?.lut)
    }
}
