package top.maary.darkbag.viewer.editor

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.models.ImageGroup
import top.maary.darkbag.preset.BuiltInScenePresets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DarkroomEditorPresetTest {

    @Test
    fun applyScenePreset_updatesSingleFrameEditConfigAndSliderState() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = DarkroomEditorViewModel(app)
        val group = ImageGroup(baseName = "TEST_SINGLE", dngUri = Uri.parse("content://test/1.dng"))
        val sunset = BuiltInScenePresets.findById("sunset_backlight")!!

        vm.processIntent(DarkroomEditorUserIntent.EnterEditMode(group))
        vm.processIntent(DarkroomEditorUserIntent.SelectTab(1)) // Highlights / Shadows
        vm.processIntent(DarkroomEditorUserIntent.ApplyScenePreset(sunset))

        val state = vm.uiState.value
        assertTrue(state.isAdjusted)
        assertNotNull(state.activeConfig)
        val activeConfig = state.activeConfig!!
        assertEquals(-0.55f, activeConfig.highlights, 0.001f)
        assertEquals(0.45f, activeConfig.shadows, 0.001f)
        assertEquals(20f, activeConfig.wbTempOffset, 0.001f)
        assertEquals(-0.55f, state.slider1Value, 0.001f)
        assertEquals(0.45f, state.slider2Value, 0.001f)
    }

    @Test
    fun applyScenePreset_updatesOnlySelectedHalfFrameIndex() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = DarkroomEditorViewModel(app)
        val group = ImageGroup(
            baseName = "TEST_HF",
            dngUri1 = Uri.parse("content://test/1.dng"),
            dngUri2 = Uri.parse("content://test/2.dng"),
            hfLayout = "SBS"
        )
        val neon = BuiltInScenePresets.findById("neon")!!

        vm.processIntent(DarkroomEditorUserIntent.EnterEditMode(group))
        vm.processIntent(DarkroomEditorUserIntent.SelectHalfFrameIndex(1))
        vm.processIntent(DarkroomEditorUserIntent.ApplyScenePreset(neon))

        val adjs = vm.uiState.value.activeConfig!!.adjustments!!
        assertEquals(0f, adjs[0].saturation, 0.001f)
        assertEquals(-0.18f, adjs[1].saturation, 0.001f)
        assertEquals(-0.50f, adjs[1].highlights, 0.001f)
        assertEquals(-0.25f, adjs[1].blacks, 0.001f)

        val customManualWb = top.maary.darkbag.models.ScenePreset(
            id = "custom_wb",
            isBuiltIn = false,
            customName = "Warm 4200K",
            renderAdjustments = top.maary.darkbag.models.BasicAdjustments(
                wbMode = 2,
                wbManualTempK = 4200f
            )
        )
        vm.processIntent(DarkroomEditorUserIntent.ApplyScenePreset(customManualWb))
        assertEquals(4200f, vm.uiState.value.activeConfig!!.adjustments!![1].wbManualTempK, 0.001f)
    }
}
