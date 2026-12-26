package top.maary.darkbag.viewer.editor

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.models.BasicAdjustments
import top.maary.darkbag.models.ColorLook
import top.maary.darkbag.models.EditConfig
import top.maary.darkbag.models.ImageGroup
import top.maary.darkbag.models.toColorLook
import top.maary.darkbag.models.withColorLook
import top.maary.darkbag.rawvideo.RawVideoPlaybackLook

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class DarkroomEditorViewModelTest {

    private lateinit var context: Application
    private lateinit var viewModel: DarkroomEditorViewModel

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        viewModel = DarkroomEditorViewModel(context)
    }

    @Test
    fun ungradedDngUsesEverydayOnEntryAndResetButRetainsPersistedEngines() {
        val dng = ImageGroup(baseName = "photo", dngUri = Uri.parse("content://photos/1.dng"))
        viewModel.processIntent(DarkroomEditorUserIntent.SetActiveGroup(dng))
        assertEquals(ColorLook.Everyday, viewModel.uiState.value.activeConfig?.toColorLook())
        viewModel.processIntent(DarkroomEditorUserIntent.EnterEditMode(dng))
        assertEquals(ColorLook.Everyday, viewModel.uiState.value.originalConfig?.toColorLook())
        viewModel.processIntent(DarkroomEditorUserIntent.ResetAdjustments)
        assertEquals(ColorLook.Everyday, viewModel.uiState.value.activeConfig?.toColorLook())
        assertFalse(viewModel.uiState.value.isAdjusted)

        for (engine in 0..3) {
            val saved = EditConfig(colorEngineMode = engine, exposure = 0.5f)
            viewModel.processIntent(DarkroomEditorUserIntent.SetActiveGroup(dng.copy(editConfig = saved)))
            viewModel.processIntent(DarkroomEditorUserIntent.ResetAdjustments)
            assertEquals(saved, viewModel.uiState.value.activeConfig)
        }
    }

    @Test
    fun rawVideoPlaybackResolvesEditedEverydayAndRestoresHeaderWhenEditsAreRemoved() {
        val playback = RawVideoPlaybackLook(context)
        val original = playback.resolve(null, "F-Log2", null)
        assertEquals(3, original.targetLogIndex)
        assertEquals(null, original.lutPath)
        val edited = playback.resolve(EditConfig().withColorLook(ColorLook.Everyday), "F-Log2", null)
        assertEquals(3, edited.targetLogIndex)
        assertEquals("builtin://everyday-v1", edited.lutPath)
        assertEquals(edited, playback.resolve(null, "builtin:5", null))
        assertEquals(-1, playback.resolve(EditConfig(colorEngineMode = 0), "F-Log2", null).targetLogIndex)
        assertEquals(original, playback.resolve(null, "F-Log2", null))

        // ModernFilm resolves to F-Log2 (3) + colorEngineMode 4 + non-null filmParams
        val filmLook = ColorLook.ModernFilm(top.maary.darkbag.models.FilmRecipe(stock = top.maary.darkbag.models.FilmStock.WARM, exposureEv = 0.25f))
        val filmResolved = playback.resolve(EditConfig().withColorLook(filmLook), "", "")
        assertEquals(3, filmResolved.targetLogIndex)
        assertEquals(top.maary.darkbag.processor.ColorProcessor.COLOR_ENGINE_C41_FILM, filmResolved.colorEngineMode)
        assertNotNull(filmResolved.filmParams)
        assertEquals(1f, filmResolved.filmParams!![0], 1e-4f)
        assertEquals(0.25f, filmResolved.filmParams[7], 1e-4f)

        // Standard engines 0..3 preserve exact colorEngineMode with targetLogIndex = -1
        for (engine in 0..3) {
            val stdResolved = playback.resolve(EditConfig().withColorLook(ColorLook.Standard(engine)), "F-Log2", null)
            assertEquals(-1, stdResolved.targetLogIndex)
            assertEquals(engine, stdResolved.colorEngineMode)
        }
    }

    @Test
    fun testDefaultState() {
        val state = viewModel.uiState.value
        assertFalse(state.isEditing)
        assertFalse(state.isAdjusted)
        assertEquals(0, state.selectedTab)
        assertEquals(0, state.selectedHalfFrameIndex)
        assertFalse(state.isHalfFrame)
        assertEquals("Exposure", state.slider1Label)
        assertEquals(0f, state.slider1Value, 0.001f)
        assertEquals("Contrast", state.slider2Label)
        assertEquals(0f, state.slider2Value, 0.001f)
        assertTrue(state.isSlider2Visible)
    }

    @Test
    fun testSetActiveGroup_singleImage() {
        val config = EditConfig(
            exposure = 1.25f,
            contrast = 0.35f,
            lut = "Kodak_Gold.cube",
            log = "D-Log"
        )
        val group = ImageGroup(
            baseName = "DARK_SINGLE_001",
            editConfig = config
        )

        viewModel.processIntent(DarkroomEditorUserIntent.SetActiveGroup(group))

        val state = viewModel.uiState.value
        assertFalse(state.isHalfFrame)
        assertEquals(1.25f, state.slider1Value, 0.001f)
        assertEquals(0.35f, state.slider2Value, 0.001f)
        assertEquals("Kodak_Gold", state.currentLutName)
        assertEquals("D-Log", state.currentLogName)
        assertEquals("1.25 EV", state.slider1DisplayValue)
        assertEquals("0.35", state.slider2DisplayValue)
    }

    @Test
    fun testEnterAndExitEditMode_applyFalse_restoresOriginalConfig() {
        val group = ImageGroup(baseName = "IMG_001")
        viewModel.processIntent(DarkroomEditorUserIntent.SetActiveGroup(group))

        viewModel.processIntent(DarkroomEditorUserIntent.EnterEditMode(group))
        assertTrue(viewModel.uiState.value.isEditing)

        viewModel.processIntent(DarkroomEditorUserIntent.UpdateSlider1(2.0f))
        assertTrue(viewModel.uiState.value.isAdjusted)
        assertEquals(2.0f, viewModel.uiState.value.slider1Value, 0.001f)

        viewModel.processIntent(DarkroomEditorUserIntent.ExitEditMode(apply = false))
        val stateAfterExit = viewModel.uiState.value
        assertFalse(stateAfterExit.isEditing)
        assertFalse(stateAfterExit.isAdjusted)
        assertEquals(0f, stateAfterExit.slider1Value, 0.001f)
    }

    @Test
    fun testEnterAndExitEditMode_applyTrue_preservesAdjustments() {
        val group = ImageGroup(baseName = "IMG_001")
        viewModel.processIntent(DarkroomEditorUserIntent.SetActiveGroup(group))

        viewModel.processIntent(DarkroomEditorUserIntent.EnterEditMode(group))
        viewModel.processIntent(DarkroomEditorUserIntent.UpdateSlider1(1.5f))
        viewModel.processIntent(DarkroomEditorUserIntent.ExitEditMode(apply = true))

        val state = viewModel.uiState.value
        assertFalse(state.isEditing)
        assertTrue(state.isAdjusted)
        assertEquals(1.5f, state.slider1Value, 0.001f)
    }

    @Test
    fun testSelectTab_updatesLabelsAndBounds() {
        // Tab 0: Light
        viewModel.processIntent(DarkroomEditorUserIntent.SelectTab(0))
        var state = viewModel.uiState.value
        assertEquals("Exposure", state.slider1Label)
        assertEquals(DarkroomEditorViewModel.EXPOSURE_MIN, state.slider1Min, 0.001f)
        assertEquals(DarkroomEditorViewModel.EXPOSURE_MAX, state.slider1Max, 0.001f)
        assertEquals("Contrast", state.slider2Label)
        assertTrue(state.isSlider2Visible)

        // Tab 1: Range
        viewModel.processIntent(DarkroomEditorUserIntent.SelectTab(1))
        state = viewModel.uiState.value
        assertEquals("Highlights", state.slider1Label)
        assertEquals("Shadows", state.slider2Label)
        assertTrue(state.isSlider2Visible)

        // Tab 2: Tone
        viewModel.processIntent(DarkroomEditorUserIntent.SelectTab(2))
        state = viewModel.uiState.value
        assertEquals("Whites", state.slider1Label)
        assertEquals("Blacks", state.slider2Label)
        assertTrue(state.isSlider2Visible)

        // Tab 3: WB (Temp & Tint)
        viewModel.processIntent(DarkroomEditorUserIntent.SelectTab(3))
        state = viewModel.uiState.value
        assertEquals("Temp", state.slider1Label)
        assertEquals(-100f, state.slider1Min, 0.001f)
        assertEquals(100f, state.slider1Max, 0.001f)
        assertEquals("Tint", state.slider2Label)
        assertEquals(-80f, state.slider2Min, 0.001f)
        assertEquals(80f, state.slider2Max, 0.001f)
        assertTrue(state.isSlider2Visible)

        // Tab 4: Color
        viewModel.processIntent(DarkroomEditorUserIntent.SelectTab(4))
        state = viewModel.uiState.value
        assertEquals("Saturation", state.slider1Label)
        assertFalse(state.isSlider2Visible)
    }

    @Test
    fun testWbAdjustmentsAndModeSelection() {
        val group = ImageGroup(baseName = "WB_TEST_001")
        viewModel.processIntent(DarkroomEditorUserIntent.SetActiveGroup(group))
        viewModel.processIntent(DarkroomEditorUserIntent.EnterEditMode(group))

        // Select Tab 3 (WB)
        viewModel.processIntent(DarkroomEditorUserIntent.SelectTab(3))
        assertEquals("Temp", viewModel.uiState.value.slider1Label)
        assertEquals("Tint", viewModel.uiState.value.slider2Label)
        assertEquals(0, viewModel.uiState.value.wbMode)

        // Adjust Temp & Tint
        viewModel.processIntent(DarkroomEditorUserIntent.UpdateSlider1(25f))
        viewModel.processIntent(DarkroomEditorUserIntent.UpdateSlider2(-12f))
        assertEquals("+25", viewModel.uiState.value.slider1DisplayValue)
        assertEquals("-12", viewModel.uiState.value.slider2DisplayValue)
        assertEquals(25f, viewModel.uiState.value.activeConfig?.wbTempOffset ?: 0f, 0.001f)
        assertEquals(-12f, viewModel.uiState.value.activeConfig?.wbTintOffset ?: 0f, 0.001f)

        // Toggle WB Mode to Ambience (1)
        viewModel.processIntent(DarkroomEditorUserIntent.SetWbMode(1))
        assertEquals(1, viewModel.uiState.value.wbMode)
        assertEquals(1, viewModel.uiState.value.activeConfig?.wbMode)

        // Exit without applying -> restored to baseline
        viewModel.processIntent(DarkroomEditorUserIntent.ExitEditMode(apply = false))
        assertEquals(0f, viewModel.uiState.value.activeConfig?.wbTempOffset ?: 0f, 0.001f)
        assertEquals(0f, viewModel.uiState.value.activeConfig?.wbTintOffset ?: 0f, 0.001f)
        assertEquals(0, viewModel.uiState.value.wbMode)
    }

    @Test
    fun testHalfFrameWbIsolation() {
        val hfGroup = ImageGroup(
            baseName = "HF_WB_001",
            dngUri1 = android.net.Uri.parse("file:///dummy1.dng"),
            dngUri2 = android.net.Uri.parse("file:///dummy2.dng"),
            hfLayout = "SBS",
            editConfig = EditConfig(
                adjustments = listOf(
                    BasicAdjustments(wbMode = 1, wbTempOffset = 30f, wbTintOffset = 10f),
                    BasicAdjustments(wbMode = 0, wbTempOffset = -20f, wbTintOffset = -5f)
                )
            )
        )
        viewModel.processIntent(DarkroomEditorUserIntent.SetActiveGroup(hfGroup))
        viewModel.processIntent(DarkroomEditorUserIntent.EnterEditMode(hfGroup))
        viewModel.processIntent(DarkroomEditorUserIntent.SelectTab(3))

        // Check Frame 1 (Index 0)
        viewModel.processIntent(DarkroomEditorUserIntent.SelectHalfFrameIndex(0))
        assertEquals(1, viewModel.uiState.value.wbMode)
        assertEquals(30f, viewModel.uiState.value.slider1Value, 0.001f)
        assertEquals(10f, viewModel.uiState.value.slider2Value, 0.001f)

        // Check Frame 2 (Index 1)
        viewModel.processIntent(DarkroomEditorUserIntent.SelectHalfFrameIndex(1))
        assertEquals(0, viewModel.uiState.value.wbMode)
        assertEquals(-20f, viewModel.uiState.value.slider1Value, 0.001f)
        assertEquals(-5f, viewModel.uiState.value.slider2Value, 0.001f)

        // Modify Frame 2 independently
        viewModel.processIntent(DarkroomEditorUserIntent.UpdateSlider1(-40f))
        viewModel.processIntent(DarkroomEditorUserIntent.SetWbMode(1))
        assertEquals(-40f, viewModel.uiState.value.slider1Value, 0.001f)
        assertEquals(1, viewModel.uiState.value.wbMode)

        // Switch back to Frame 1: must remain unchanged
        viewModel.processIntent(DarkroomEditorUserIntent.SelectHalfFrameIndex(0))
        assertEquals(30f, viewModel.uiState.value.slider1Value, 0.001f)
        assertEquals(1, viewModel.uiState.value.wbMode)
    }

    @Test
    fun testHalfFrameAdjustmentIsolation() {
        val hfGroup = ImageGroup(
            baseName = "HF_001",
            dngUri1 = android.net.Uri.parse("file:///dummy1.dng"),
            dngUri2 = android.net.Uri.parse("file:///dummy2.dng"),
            hfLayout = "SBS",
            editConfig = EditConfig(
                adjustments = listOf(
                    BasicAdjustments(exposure = 0.5f, contrast = 0.1f),
                    BasicAdjustments(exposure = -0.5f, contrast = -0.1f)
                )
            )
        )

        viewModel.processIntent(DarkroomEditorUserIntent.SetActiveGroup(hfGroup))
        assertTrue(viewModel.uiState.value.isHalfFrame)

        // Select Frame 1 (Index 0)
        viewModel.processIntent(DarkroomEditorUserIntent.SelectHalfFrameIndex(0))
        assertEquals(0.5f, viewModel.uiState.value.slider1Value, 0.001f)
        assertEquals(0.1f, viewModel.uiState.value.slider2Value, 0.001f)

        // Select Frame 2 (Index 1)
        viewModel.processIntent(DarkroomEditorUserIntent.SelectHalfFrameIndex(1))
        assertEquals(-0.5f, viewModel.uiState.value.slider1Value, 0.001f)
        assertEquals(-0.1f, viewModel.uiState.value.slider2Value, 0.001f)

        // Update Frame 2 exposure
        viewModel.processIntent(DarkroomEditorUserIntent.UpdateSlider1(-1.5f))
        assertEquals(-1.5f, viewModel.uiState.value.slider1Value, 0.001f)

        // Switch back to Frame 1 and ensure it remained 0.5f
        viewModel.processIntent(DarkroomEditorUserIntent.SelectHalfFrameIndex(0))
        assertEquals(0.5f, viewModel.uiState.value.slider1Value, 0.001f)

        val activeConfig = viewModel.uiState.value.activeConfig
        assertNotNull(activeConfig)
        assertEquals(0.5f, activeConfig?.adjustments?.get(0)?.exposure ?: 0f, 0.001f)
        assertEquals(-1.5f, activeConfig?.adjustments?.get(1)?.exposure ?: 0f, 0.001f)
    }

    @Test
    fun testToggleSwap_halfFrame() {
        val hfGroup = ImageGroup(
            baseName = "HF_001",
            dngUri1 = android.net.Uri.parse("file:///dummy1.dng"),
            dngUri2 = android.net.Uri.parse("file:///dummy2.dng"),
            editConfig = EditConfig(
                adjustments = listOf(
                    BasicAdjustments(exposure = 1.0f),
                    BasicAdjustments(exposure = -1.0f)
                )
            )
        )
        viewModel.processIntent(DarkroomEditorUserIntent.SetActiveGroup(hfGroup))

        assertFalse(viewModel.uiState.value.isSwapped)
        viewModel.processIntent(DarkroomEditorUserIntent.ToggleSwap)
        assertTrue(viewModel.uiState.value.isSwapped)
        assertTrue(viewModel.uiState.value.activeConfig?.isSwapped == true)
    }

    @Test
    fun testToggleTimestampAndSetFlare() {
        val group = ImageGroup(baseName = "IMG_001")
        viewModel.processIntent(DarkroomEditorUserIntent.SetActiveGroup(group))

        assertFalse(viewModel.uiState.value.showTimestamp)
        viewModel.processIntent(DarkroomEditorUserIntent.ToggleTimestamp)
        assertTrue(viewModel.uiState.value.showTimestamp)
        assertTrue(viewModel.uiState.value.activeConfig?.showTimestamp == true)

        assertEquals(-1, viewModel.uiState.value.flareType)
        viewModel.processIntent(DarkroomEditorUserIntent.SetFlareType(2))
        assertEquals(2, viewModel.uiState.value.flareType)
        assertEquals(2, viewModel.uiState.value.activeConfig?.flareType)
    }

    @Test
    fun testResetAdjustments() {
        val initialConfig = EditConfig(exposure = 0f, contrast = 0f)
        val group = ImageGroup(baseName = "IMG_001", editConfig = initialConfig)
        viewModel.processIntent(DarkroomEditorUserIntent.SetActiveGroup(group))

        viewModel.processIntent(DarkroomEditorUserIntent.UpdateSlider1(2.5f))
        viewModel.processIntent(DarkroomEditorUserIntent.SetLut("Custom.cube"))
        assertTrue(viewModel.uiState.value.isAdjusted)

        viewModel.processIntent(DarkroomEditorUserIntent.ResetAdjustments)
        val state = viewModel.uiState.value
        assertFalse(state.isAdjusted)
        assertFalse(state.isEditing)
        assertEquals(0f, state.slider1Value, 0.001f)
        assertEquals("None", state.currentLutName)
    }
}
