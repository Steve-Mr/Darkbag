package top.maary.darkbag.viewer.editor

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import top.maary.darkbag.models.BasicAdjustments
import top.maary.darkbag.models.EditConfig
import top.maary.darkbag.models.ImageGroup
import top.maary.darkbag.models.MultiCameraLensItem
import top.maary.darkbag.pipeline.darkroom.model.DarkroomRenderSpec
import top.maary.darkbag.pipeline.darkroom.model.DarkroomSource
import top.maary.darkbag.pipeline.darkroom.model.RenderOutputFormat
import top.maary.darkbag.pipeline.darkroom.sink.BitmapPreviewSink
import top.maary.darkbag.pipeline.model.DigitalEmulsionCatalog
import top.maary.darkbag.pipeline.model.DigitalFilmRecipe
import top.maary.darkbag.pipeline.model.DigitalFilmViewMode
import top.maary.darkbag.pipeline.model.DigitalPrintCatalog
import top.maary.darkbag.pipeline.model.EmulsionOverrides
import top.maary.darkbag.repository.SettingsRepository

@RunWith(RobolectricTestRunner::class)
class DarkroomEditorViewModelDigitalFilmTest {

    private fun sampleDngGroup(log: String = "None", lut: String? = null): ImageGroup {
        return ImageGroup(
            baseName = "IMG_TEST_001",
            jpgUri = Uri.parse("content://media/external/images/1"),
            dngUri = Uri.parse("content://media/external/images/2"),
            captureTime = 1000L,
            editConfig = EditConfig(log = log, lut = lut)
        )
    }

    private fun sampleJpgOnlyGroup(): ImageGroup {
        return ImageGroup(
            baseName = "IMG_JPG_ONLY",
            jpgUri = Uri.parse("content://media/external/images/3"),
            dngUri = null,
            captureTime = 1000L
        )
    }

    @Test
    fun viewModesEnabledOnlyForDngDigitalFilmAndResetWhenSwitchingToLogOrLut() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = DarkroomEditorViewModel(app)

        vm.processIntent(DarkroomEditorUserIntent.SetActiveGroup(sampleJpgOnlyGroup()))
        assertFalse(vm.uiState.value.canUseDigitalFilmViewModes)
        vm.processIntent(DarkroomEditorUserIntent.SetDigitalFilmViewMode(DigitalFilmViewMode.NEGATIVE))
        assertEquals(DigitalFilmViewMode.POSITIVE, vm.uiState.value.digitalFilmViewMode)

        vm.processIntent(DarkroomEditorUserIntent.SetActiveGroup(sampleDngGroup()))
        assertTrue(vm.uiState.value.canUseDigitalFilmViewModes)

        vm.processIntent(DarkroomEditorUserIntent.SetDigitalFilmViewMode(DigitalFilmViewMode.NEGATIVE))
        assertEquals(DigitalFilmViewMode.NEGATIVE, vm.uiState.value.digitalFilmViewMode)

        // Same-group metadata hydration preserves NEGATIVE view mode
        val hydrated = sampleDngGroup().copy(metadataLoaded = true)
        vm.processIntent(DarkroomEditorUserIntent.SetActiveGroup(hydrated))
        assertEquals(DigitalFilmViewMode.NEGATIVE, vm.uiState.value.digitalFilmViewMode)

        // Switching to another photo resets view mode to POSITIVE
        vm.processIntent(DarkroomEditorUserIntent.SetActiveGroup(sampleDngGroup().copy(baseName = "IMG_TEST_002")))
        assertEquals(DigitalFilmViewMode.POSITIVE, vm.uiState.value.digitalFilmViewMode)

        // Switching to Log curve automatically resets view mode to POSITIVE
        vm.processIntent(DarkroomEditorUserIntent.SetDigitalFilmViewMode(DigitalFilmViewMode.NEGATIVE))
        assertEquals(DigitalFilmViewMode.NEGATIVE, vm.uiState.value.digitalFilmViewMode)
        vm.processIntent(DarkroomEditorUserIntent.SetLog("F-Log2"))
        assertFalse(vm.uiState.value.canUseDigitalFilmViewModes)
        assertEquals(DigitalFilmViewMode.POSITIVE, vm.uiState.value.digitalFilmViewMode)
    }

    @Test
    fun multiCameraBitmapSpecUsesActiveLensSingleDngAndResetsNegativeOnLensSwitch() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = DarkroomEditorViewModel(app)

        val multiGroup = ImageGroup(
            baseName = "IMG_MULTI_001",
            jpgUri = Uri.parse("content://media/external/images/10"),
            isMultiCamera = true,
            multiCameraLenses = listOf(
                MultiCameraLensItem("0.6x", 0.6f, Uri.parse("content://media/11"), Uri.parse("content://media/12")),
                MultiCameraLensItem("1.0x", 1.0f, Uri.parse("content://media/13"), Uri.parse("content://media/14"))
            ),
            multiDngUris = listOf(Uri.parse("content://media/12"), Uri.parse("content://media/14")),
            captureTime = 1000L,
            editConfig = EditConfig(log = "None", lut = null)
        )

        vm.processIntent(DarkroomEditorUserIntent.SetActiveGroup(multiGroup))
        assertTrue(vm.uiState.value.canUseDigitalFilmViewModes)
        vm.processIntent(DarkroomEditorUserIntent.SetDigitalFilmViewMode(DigitalFilmViewMode.NEGATIVE))
        assertEquals(DigitalFilmViewMode.NEGATIVE, vm.uiState.value.digitalFilmViewMode)

        vm.processIntent(DarkroomEditorUserIntent.SelectMultiCameraLens(1))
        assertEquals(DigitalFilmViewMode.POSITIVE, vm.uiState.value.digitalFilmViewMode)

        val spec = DarkroomRenderSpec.fromImageGroup(
            context = app,
            group = multiGroup,
            editConfig = EditConfig(),
            sink = BitmapPreviewSink(),
            outputFormat = RenderOutputFormat.BITMAP,
            selectedLensIndex = 1
        )
        assertTrue(spec.source is DarkroomSource.Single)
        assertEquals(Uri.parse("content://media/14"), (spec.source as DarkroomSource.Single).dngUri)
    }

    @Test
    fun darkroomWorkbenchRecipeUpdateDoesNotMutateCameraGlobalPreferences() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val settingsRepo = SettingsRepository.getInstance(app)
        settingsRepo.setDigitalFilmPresetId(DigitalEmulsionCatalog.ID_DEFAULT)
        val initialGlobalId = settingsRepo.current().digitalFilmPresetId

        val vm = DarkroomEditorViewModel(app)
        vm.processIntent(DarkroomEditorUserIntent.SetActiveGroup(sampleDngGroup()))
        vm.processIntent(DarkroomEditorUserIntent.SetFilmWorkbenchOpen(true))
        assertTrue(vm.uiState.value.isFilmWorkbenchOpen)

        val editedRecipe = DigitalFilmRecipe.forEmulsion(DigitalEmulsionCatalog.ID_NOCTURNE).copy(
            printStyleId = DigitalPrintCatalog.ID_DEEP_PRINT,
            emulsionOverrides = EmulsionOverrides(exposureRatingEv = 1.25f, developmentPush = 0.5f, grainScale = 1.4f)
        )
        vm.processIntent(DarkroomEditorUserIntent.UpdateDigitalFilmRecipe(editedRecipe))

        assertTrue(vm.uiState.value.isAdjusted)
        assertEquals(editedRecipe.clamped(), vm.uiState.value.activeConfig?.digitalFilmRecipe)
        assertEquals(initialGlobalId, settingsRepo.current().digitalFilmPresetId)

        vm.processIntent(DarkroomEditorUserIntent.ResetDigitalFilmRecipe)
        assertEquals(
            DigitalEmulsionCatalog.findById(DigitalEmulsionCatalog.ID_NOCTURNE).toRecipe(),
            vm.uiState.value.activeConfig?.digitalFilmRecipe
        )
    }

    @Test
    fun halfFrameNegativeModePreservesSwapAndPerFrameAdjustmentState() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = DarkroomEditorViewModel(app)
        val hfGroup = ImageGroup(
            baseName = "IMG_HF_001",
            jpgUri = Uri.parse("content://media/external/images/20"),
            dngUri1 = Uri.parse("content://media/external/images/21"),
            dngUri2 = Uri.parse("content://media/external/images/22"),
            captureTime = 1000L,
            editConfig = EditConfig(
                log = "None",
                lut = null,
                adjustments = listOf(BasicAdjustments(exposure = 0.0f), BasicAdjustments(exposure = 0.0f))
            )
        )

        vm.processIntent(DarkroomEditorUserIntent.SetActiveGroup(hfGroup))
        assertTrue(vm.uiState.value.canUseDigitalFilmViewModes)
        vm.processIntent(DarkroomEditorUserIntent.SetDigitalFilmViewMode(DigitalFilmViewMode.NEGATIVE))
        assertEquals(DigitalFilmViewMode.NEGATIVE, vm.uiState.value.digitalFilmViewMode)

        vm.processIntent(DarkroomEditorUserIntent.ToggleSwap)
        assertTrue(vm.uiState.value.isSwapped)
        assertEquals(DigitalFilmViewMode.NEGATIVE, vm.uiState.value.digitalFilmViewMode)

        vm.processIntent(DarkroomEditorUserIntent.SelectHalfFrameIndex(1))
        vm.processIntent(DarkroomEditorUserIntent.UpdateSlider1(0.5f))
        assertEquals(0.5f, vm.uiState.value.activeConfig?.adjustments?.getOrNull(0)?.exposure ?: 0f, 1e-4f)
    }
}
