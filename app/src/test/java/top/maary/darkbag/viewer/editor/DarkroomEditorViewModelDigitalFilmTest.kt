package top.maary.darkbag.viewer.editor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import top.maary.darkbag.models.EditConfig
import top.maary.darkbag.models.ImageGroup
import top.maary.darkbag.pipeline.model.DigitalEmulsionCatalog
import top.maary.darkbag.pipeline.model.DigitalFilmRecipe
import top.maary.darkbag.pipeline.model.DigitalFilmViewMode
import top.maary.darkbag.pipeline.model.DigitalPrintCatalog
import top.maary.darkbag.pipeline.model.EmulsionOverrides
import top.maary.darkbag.repository.SettingsRepository
import top.maary.darkbag.viewer.export.ViewerExportCoordinator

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
        vm.processIntent(DarkroomEditorUserIntent.SetDigitalFilmViewMode(DigitalFilmViewMode.SPLIT_CURTAIN))
        assertEquals(DigitalFilmViewMode.POSITIVE, vm.uiState.value.digitalFilmViewMode)

        vm.processIntent(DarkroomEditorUserIntent.SetActiveGroup(sampleDngGroup()))
        assertTrue(vm.uiState.value.canUseDigitalFilmViewModes)

        vm.processIntent(DarkroomEditorUserIntent.SetDigitalFilmViewMode(DigitalFilmViewMode.SPLIT_CURTAIN))
        assertEquals(DigitalFilmViewMode.SPLIT_CURTAIN, vm.uiState.value.digitalFilmViewMode)

        vm.processIntent(DarkroomEditorUserIntent.UpdateSplitCurtainRatio(0.72f))
        assertEquals(0.72f, vm.uiState.value.splitCurtainRatio, 1e-4f)

        // Switching to Log curve automatically hides capsule & resets view mode to POSITIVE
        vm.processIntent(DarkroomEditorUserIntent.SetLog("F-Log2"))
        assertFalse(vm.uiState.value.canUseDigitalFilmViewModes)
        assertEquals(DigitalFilmViewMode.POSITIVE, vm.uiState.value.digitalFilmViewMode)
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
    fun composeSplitComparisonBitmapPlacesPositiveLeftAndNegativeRight() {
        val pos = Bitmap.createBitmap(100, 40, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.RED)
        }
        val neg = Bitmap.createBitmap(100, 40, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLUE)
        }
        val composite = ViewerExportCoordinator.composeSplitComparisonBitmap(pos, neg, 0.5f)
        try {
            assertEquals(100, composite.width)
            assertEquals(40, composite.height)
            assertEquals(Color.RED, composite.getPixel(20, 20))
            assertEquals(Color.BLUE, composite.getPixel(80, 20))
        } finally {
            pos.recycle()
            neg.recycle()
            composite.recycle()
        }
    }
}
