package top.maary.darkbag.preset

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import top.maary.darkbag.camera.state.CameraRuntimeStateHolder
import top.maary.darkbag.fragments.gallery.GalleryBatchActionHelper
import top.maary.darkbag.models.BasicAdjustments
import top.maary.darkbag.models.EditConfig
import top.maary.darkbag.models.ImageGroup
import top.maary.darkbag.models.PresetApplyScope
import top.maary.darkbag.models.ScenePreset
import top.maary.darkbag.models.ScenePresetCaptureConfig
import top.maary.darkbag.models.ScenePresetCategory
import top.maary.darkbag.pipeline.model.DigitalEmulsionCatalog
import top.maary.darkbag.pipeline.model.DigitalFilmRecipe
import top.maary.darkbag.pipeline.model.DigitalPrintCatalog
import top.maary.darkbag.pipeline.model.EmulsionOverrides
import top.maary.darkbag.repository.ScenePresetRepository
import top.maary.darkbag.viewer.editor.DarkroomEditorUserIntent
import top.maary.darkbag.viewer.editor.DarkroomEditorViewModel
import top.maary.darkbag.viewmodel.ScenePresetEditorViewModel

@RunWith(RobolectricTestRunner::class)
class ScenePresetDigitalFilmTest {

    @Test
    fun scenePresetRepositoryRoundTripsDigitalFilmRecipeAndSupportsLegacyJson() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val repo = ScenePresetRepository.getInstance(app)
        val recipe = DigitalFilmRecipe.forEmulsion(DigitalEmulsionCatalog.ID_NOCTURNE).copy(
            printStyleId = DigitalPrintCatalog.ID_DEEP_PRINT,
            emulsionOverrides = EmulsionOverrides(exposureRatingEv = 0.5f, developmentPush = 1.0f, grainScale = 1.2f)
        )
        val preset = ScenePreset(
            id = "custom_film_test",
            isBuiltIn = false,
            customName = "Night Walk",
            customTip = "1x · +0.5 EV",
            category = ScenePresetCategory.CUSTOM,
            captureConfig = ScenePresetCaptureConfig(),
            renderAdjustments = BasicAdjustments(),
            colorEngineMode = 4,
            digitalFilmRecipe = recipe,
            enableLutOpticalFinish = false
        )
        repo.saveCustomPreset(preset)
        try {
            val loaded = repo.getCustomPresets().first { it.id == "custom_film_test" }
            assertEquals(recipe.clamped(), loaded.digitalFilmRecipe)
            assertEquals(false, loaded.enableLutOpticalFinish)
        } finally {
            repo.deleteCustomPreset("custom_film_test")
        }

        // Built-in presets without digitalFilmRecipe remain backward-compatible (null)
        val builtIn = BuiltInScenePresets.findById("sunny_street")
        assertNull(builtIn?.digitalFilmRecipe)
    }

    @Test
    fun runtimeStateScopesEffectiveDigitalFilmRecipeAndOpticalFinish() {
        val state = CameraRuntimeStateHolder()
        val globalRecipe = DigitalFilmRecipe.forEmulsion(DigitalEmulsionCatalog.ID_DEFAULT)
        val presetRecipe = DigitalFilmRecipe.forEmulsion(DigitalEmulsionCatalog.ID_AMBER)

        state.activeScenePreset = ScenePreset(
            id = "p1",
            isBuiltIn = false,
            customName = "Amber Street",
            digitalFilmRecipe = presetRecipe,
            enableLutOpticalFinish = false
        )
        state.presetApplyScope = PresetApplyScope(applyLens = true, applyExposureAndRaw = true, applyColor = true)
        state.isPresetLutOverridden = false

        assertEquals(presetRecipe, state.effectiveDigitalFilmRecipe(globalRecipe))
        assertFalse(state.effectiveLutOpticalFinish(true))

        // Manual override or applyColor = false falls back to global
        state.isPresetLutOverridden = true
        assertEquals(globalRecipe, state.effectiveDigitalFilmRecipe(globalRecipe))
        assertTrue(state.effectiveLutOpticalFinish(true))
    }

    @Test
    fun draftMapperAndDarkroomApplyScenePresetPropagateDigitalFilmRecipe() {
        val recipe = DigitalFilmRecipe.forEmulsion(DigitalEmulsionCatalog.ID_AIR).copy(
            printStyleId = DigitalPrintCatalog.ID_CRISP
        )
        val preset = ScenePreset(
            id = "custom_air",
            isBuiltIn = false,
            customName = "Airy",
            colorEngineMode = 4,
            digitalFilmRecipe = recipe,
            enableLutOpticalFinish = true
        )
        val draft = ScenePresetDraftMapper.fromPreset(preset, "Airy", "", "Copy")
        assertEquals(recipe, draft.digitalFilmRecipe)
        assertFalse(ScenePresetDraftMapper.hasUnsavedChanges(draft, draft.copy()))
        assertTrue(
            ScenePresetDraftMapper.hasUnsavedChanges(
                draft,
                draft.copy(digitalFilmRecipe = DigitalFilmRecipe.forEmulsion(DigitalEmulsionCatalog.ID_SILVER_MONO))
            )
        )

        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = DarkroomEditorViewModel(app)
        val group = ImageGroup(
            baseName = "IMG_PRESET_01",
            jpgUri = Uri.parse("content://media/external/images/10"),
            dngUri = Uri.parse("content://media/external/images/11"),
            captureTime = 1000L,
            editConfig = EditConfig(log = "F-Log2", lut = "Sample.cube")
        )
        vm.processIntent(DarkroomEditorUserIntent.SetActiveGroup(group))
        assertFalse(vm.uiState.value.canUseDigitalFilmViewModes)

        vm.processIntent(DarkroomEditorUserIntent.ApplyScenePreset(preset))
        assertEquals(recipe, vm.uiState.value.activeConfig?.digitalFilmRecipe)
        assertEquals("None", vm.uiState.value.currentLogName)
        assertEquals("None", vm.uiState.value.currentLutName)
        assertTrue(vm.uiState.value.canUseDigitalFilmViewModes)
    }

    @Test
    fun galleryBatchBuildConfigPreservesFilmRecipeAndOpticalFinish() {
        val recipe = DigitalFilmRecipe.forEmulsion(DigitalEmulsionCatalog.ID_SILVER_MONO)
        val out = GalleryBatchActionHelper.buildBatchGradedEditConfig(
            base = EditConfig(),
            logName = "None",
            lutName = null,
            filmRecipe = recipe,
            opticalFinish = false
        )
        assertEquals("None", out.log)
        assertEquals("None", out.lut)
        assertEquals(5, out.colorEngineMode)
        assertFalse(out.enableLutOpticalFinish)
        assertEquals(recipe, out.digitalFilmRecipe)
    }

    @Test
    fun scenePresetEditorViewModelUpdatesDigitalFilmAndEnforcesMutualExclusion() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = ScenePresetEditorViewModel(app)
        vm.load(null)

        vm.updateDigitalFilmEmulsion(DigitalEmulsionCatalog.ID_AMBER)
        val afterFilm = vm.uiState.value.draft
        assertEquals(DigitalEmulsionCatalog.ID_AMBER, afterFilm.digitalFilmRecipe?.emulsionId)
        assertEquals(DigitalPrintCatalog.ID_CRISP, afterFilm.digitalFilmRecipe?.printStyleId)
        assertNull(afterFilm.log)
        assertNull(afterFilm.lut)
        assertTrue(vm.uiState.value.hasUnsavedChanges)

        vm.updateDigitalFilmPrintStyle(DigitalPrintCatalog.ID_DEEP_PRINT)
        assertEquals(DigitalPrintCatalog.ID_DEEP_PRINT, vm.uiState.value.draft.digitalFilmRecipe?.printStyleId)

        // Switching to Log clears digitalFilmRecipe
        vm.updateLog("F-Log2")
        assertEquals("F-Log2", vm.uiState.value.draft.log)
        assertNull(vm.uiState.value.draft.digitalFilmRecipe)

        // Switching back to Digital Film clears Log/LUT
        vm.updateDigitalFilmEmulsion(DigitalEmulsionCatalog.ID_NOCTURNE)
        assertEquals(DigitalEmulsionCatalog.ID_NOCTURNE, vm.uiState.value.draft.digitalFilmRecipe?.emulsionId)
        assertNull(vm.uiState.value.draft.log)
        assertNull(vm.uiState.value.draft.lut)

        // Follow Global clears digitalFilmRecipe
        vm.updateDigitalFilmEmulsion(null)
        assertNull(vm.uiState.value.draft.digitalFilmRecipe)
    }
}
