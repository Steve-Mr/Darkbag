package top.maary.darkbag.ui

import android.content.Context
import android.view.LayoutInflater
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.R
import top.maary.darkbag.databinding.CameraUiContainerBinding
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.repository.SettingsRepository
import top.maary.darkbag.utils.LutManager
import java.io.File
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ColorRecipeSyncAndIsolationTest {

    private lateinit var themedContext: Context
    private lateinit var lutManager: LutManager

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        themedContext = android.view.ContextThemeWrapper(app, R.style.AppTheme)
        lutManager = LutManager(themedContext)
        lutManager.lutDir.listFiles()?.forEach { it.delete() }
        SettingsRepository.resetForTest(themedContext)
        SettingsRepository.getInstance(themedContext).awaitHydratedBlocking()
    }

    @After
    fun tearDown() {
        lutManager.lutDir.listFiles()?.forEach { it.delete() }
        SettingsRepository.resetForTest(themedContext)
    }

    @Test
    fun testBindRecipeRow_InactiveStateReflectsOffAndPorcelainStyling() {
        val root = FrameLayout(themedContext)
        val binding = CameraUiContainerBinding.inflate(LayoutInflater.from(themedContext), root)
        val density = themedContext.resources.displayMetrics.density

        // When both Log and LUT are None or null -> Digital Film is active
        CameraBentoDeckView.bindRecipeRow(binding, "None", null)

        val logBtn = binding.bentoLogButton!!
        val lutBtn = binding.lutSwitcherButton

        assertEquals(themedContext.getString(top.maary.darkbag.R.string.camera_recipe_film_badge), logBtn.text.toString())
        assertEquals(themedContext.getString(top.maary.darkbag.R.string.camera_recipe_film_default), lutBtn.text.toString())

        // Inactive styling: 14dp radius, strokeWidth = 0
        assertEquals((14f * density).roundToInt(), logBtn.cornerRadius)
        assertEquals(0, logBtn.strokeWidth)
        assertEquals((14f * density).roundToInt(), lutBtn.cornerRadius)
        assertEquals(0, lutBtn.strokeWidth)

        // When activeLutName is explicitly string "None"
        CameraBentoDeckView.bindRecipeRow(binding, "None", "None")
        assertEquals(themedContext.getString(top.maary.darkbag.R.string.camera_recipe_film_badge), logBtn.text.toString())
        assertEquals(themedContext.getString(top.maary.darkbag.R.string.camera_recipe_film_default), lutBtn.text.toString())
        assertEquals(0, lutBtn.strokeWidth)
    }

    @Test
    fun testBindRecipeRow_ActiveStateReflectsLabelsAndSquircleMorph() {
        val root = FrameLayout(themedContext)
        val binding = CameraUiContainerBinding.inflate(LayoutInflater.from(themedContext), root)
        val density = themedContext.resources.displayMetrics.density

        // When Log is F-Log2 and LUT is ClassicChrome.cube
        CameraBentoDeckView.bindRecipeRow(binding, "F-Log2", "ClassicChrome.cube")

        val logBtn = binding.bentoLogButton!!
        val lutBtn = binding.lutSwitcherButton

        assertEquals("F-Log2", logBtn.text.toString())
        assertEquals("ClassicChrome", lutBtn.text.toString())

        // Active styling: 12dp squircle morph, 1.5dp strokeWidth
        assertEquals((12f * density).roundToInt(), logBtn.cornerRadius)
        assertEquals((1.5f * density).roundToInt(), logBtn.strokeWidth)
        assertEquals((12f * density).roundToInt(), lutBtn.cornerRadius)
        assertEquals((1.5f * density).roundToInt(), lutBtn.strokeWidth)
    }

    @Test
    fun testColorRecipeBottomSheet_DoesNotPolluteOrReadCameraPrefs() {
        // Set camera global preferences to F-Log2 and Fuji_ProNeg.cube
        val repo = SettingsRepository.getInstance(themedContext)
        repo.edit {
            this[PreferenceKeys.TARGET_LOG] = "F-Log2"
            this[PreferenceKeys.ACTIVE_LUT] = "Fuji_ProNeg.cube"
        }

        // Viewer/Playground opens sheet with initialLog = "None" and initialLut = null
        var selectedLogResult: String? = null
        var selectedLutResult: String? = null

        val dialog = ColorRecipeBottomSheet.show(
            context = themedContext,
            lutManager = lutManager,
            initialLog = "None",
            initialLut = null
        ) { log, lut ->
            selectedLogResult = log
            selectedLutResult = lut
        }

        // Camera preferences must remain completely untouched!
        assertEquals("F-Log2", repo.current().targetLog)
        assertEquals("Fuji_ProNeg.cube", repo.current().activeLut)

        // Dismiss sheet
        dialog.dismiss()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        // When dismissed without user modification, callback is NOT invoked, preventing false edit state in viewer
        assertNull(selectedLogResult)
        assertNull(selectedLutResult)

        // Camera preferences are still strictly untouched after dismissal!
        assertEquals("F-Log2", repo.current().targetLog)
        assertEquals("Fuji_ProNeg.cube", repo.current().activeLut)
    }

    @Test
    fun testColorRecipeBottomSheet_SelectingLogNoneResetsIncompatibleLut() {
        // Create an F-Log2 exclusive LUT
        val fLogFile = File(lutManager.lutDir, "Fuji_Classic.cube").apply { writeText("LUT_3D_SIZE 2\n0 0 0\n1 1 1") }
        lutManager.setAssociatedLog(fLogFile.name, "F-Log2")

        var lastLog: String? = "F-Log2"
        var lastLut: String? = "Fuji_Classic.cube"

        val dialog = ColorRecipeBottomSheet.show(
            context = themedContext,
            lutManager = lutManager,
            initialLog = "F-Log2",
            initialLut = "Fuji_Classic.cube"
        ) { log, lut ->
            lastLog = log
            lastLut = lut
        }

        // Find the "None" Log button inside the dialog's content view
        val contentView = dialog.findViewById<android.view.ViewGroup>(android.R.id.content)
            ?: dialog.window?.decorView as android.view.ViewGroup

        val buttons = mutableListOf<MaterialButton>()
        fun findButtons(view: android.view.View) {
            if (view is MaterialButton) buttons.add(view)
            if (view is android.view.ViewGroup) {
                for (i in 0 until view.childCount) {
                    findButtons(view.getChildAt(i))
                }
            }
        }
        findButtons(contentView)

        val noneLogBtn = buttons.firstOrNull { it.tag == "None" || (it.text.toString() == "None" && it.tag != null) }
        org.junit.Assert.assertNotNull("Log 'None' button should exist", noneLogBtn)

        noneLogBtn!!.performClick()

        // Clicking Log -> None MUST reset incompatible LUT to null
        assertEquals("None", lastLog)
        assertNull(lastLut)

        dialog.dismiss()
        assertEquals("None", lastLog)
        assertNull(lastLut)
    }

    @Test
    fun testColorRecipeBottomSheet_ResetButtonResetsAllToNone() {
        var lastLog: String? = "F-Log2"
        var lastLut: String? = "SomeLut.cube"

        val dialog = ColorRecipeBottomSheet.show(
            context = themedContext,
            lutManager = lutManager,
            initialLog = "F-Log2",
            initialLut = "SomeLut.cube"
        ) { log, lut ->
            lastLog = log
            lastLut = lut
        }

        val contentView = dialog.findViewById<android.view.ViewGroup>(android.R.id.content)
            ?: dialog.window?.decorView as android.view.ViewGroup

        val buttons = mutableListOf<MaterialButton>()
        fun findButtons(view: android.view.View) {
            if (view is MaterialButton) buttons.add(view)
            if (view is android.view.ViewGroup) {
                for (i in 0 until view.childCount) {
                    findButtons(view.getChildAt(i))
                }
            }
        }
        findButtons(contentView)

        val resetBtn = buttons.firstOrNull { it.text.toString().equals("Reset", ignoreCase = true) }
        org.junit.Assert.assertNotNull("Reset button should exist", resetBtn)

        resetBtn!!.performClick()

        assertEquals("None", lastLog)
        assertNull(lastLut)

        dialog.dismiss()
        assertEquals("None", lastLog)
        assertNull(lastLut)
    }

    @Test
    fun testColorRecipeBottomSheet_DismissWithoutModificationDoesNotEmitCallback() {
        var callbackInvocationCount = 0

        val dialog = ColorRecipeBottomSheet.show(
            context = themedContext,
            lutManager = lutManager,
            initialLog = "F-Log2",
            initialLut = "SomeLut.cube"
        ) { _, _ ->
            callbackInvocationCount++
        }

        // User does not click anything and simply dismisses the sheet
        dialog.dismiss()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        // Callback must NOT be invoked when user only viewed without modifying
        assertEquals(0, callbackInvocationCount)
    }

    @Test
    fun testColorRecipeBottomSheet_TwoModeDistinctionAndOpticalFinishToggle() {
        val repo = SettingsRepository.getInstance(themedContext)
        repo.setLutOpticalFinishEnabled(true)

        var lastLog: String? = null
        var lastLut: String? = null
        var opticalFinishChangedTo: Boolean? = null

        val dialog = ColorRecipeBottomSheet.show(
            context = themedContext,
            lutManager = lutManager,
            initialLog = "F-Log2",
            initialLut = null,
            persistToPrefs = false,
            initialLutOpticalFinish = true,
            onLutOpticalFinishChanged = { enabled ->
                opticalFinishChangedTo = enabled
            }
        ) { log, lut ->
            lastLog = log
            lastLut = lut
        }

        val contentView = dialog.findViewById<android.view.ViewGroup>(android.R.id.content)
            ?: dialog.window?.decorView as android.view.ViewGroup

        val tabFilm = contentView.findViewWithTag<android.view.View>(ColorRecipeBottomSheet.TAG_TAB_DIGITAL_FILM)
        val panelFilm = contentView.findViewWithTag<android.view.View>(ColorRecipeBottomSheet.TAG_PANEL_DIGITAL_FILM)
        val panelLogLut = contentView.findViewWithTag<android.view.View>(ColorRecipeBottomSheet.TAG_PANEL_LOG_LUT)
        val statusView = contentView.findViewWithTag<android.widget.TextView>(ColorRecipeBottomSheet.TAG_LOG_LUT_STATUS)
        val opticalSwitch = contentView.findViewWithTag<com.google.android.material.materialswitch.MaterialSwitch>(
            ColorRecipeBottomSheet.TAG_OPTICAL_FINISH_SWITCH
        )

        // Flat Log starts in LOG_LUT mode, shows flat Log warning, and disables Optical Finish
        assertEquals(android.view.View.GONE, panelFilm.visibility)
        assertEquals(android.view.View.VISIBLE, panelLogLut.visibility)
        assertEquals(
            themedContext.getString(top.maary.darkbag.R.string.color_recipe_status_flat_log),
            statusView.text.toString()
        )
        assertEquals(false, opticalSwitch.isEnabled)

        // Switching to Digital Film tab clears Log/LUT and shows Digital Film panel
        tabFilm.performClick()
        assertEquals(android.view.View.VISIBLE, panelFilm.visibility)
        assertEquals(android.view.View.GONE, panelLogLut.visibility)
        assertEquals("None", lastLog)
        assertNull(lastLut)
        assertNull(opticalFinishChangedTo)
        // Global SettingsRepository must stay untouched when persistToPrefs = false
        assertEquals(true, repo.current().lutOpticalFinishEnabled)

        dialog.dismiss()
    }

    @Test
    fun testColorRecipeBottomSheet_LutActiveEnablesOpticalFinishToggle() {
        var opticalFinishChangedTo: Boolean? = null

        val dialog = ColorRecipeBottomSheet.show(
            context = themedContext,
            lutManager = lutManager,
            initialLog = "F-Log2",
            initialLut = "ClassicChrome.cube",
            persistToPrefs = false,
            initialLutOpticalFinish = true,
            onLutOpticalFinishChanged = { enabled ->
                opticalFinishChangedTo = enabled
            }
        ) { _, _ -> }

        val contentView = dialog.findViewById<android.view.ViewGroup>(android.R.id.content)
            ?: dialog.window?.decorView as android.view.ViewGroup
        val statusView = contentView.findViewWithTag<android.widget.TextView>(ColorRecipeBottomSheet.TAG_LOG_LUT_STATUS)
        val opticalSwitch = contentView.findViewWithTag<com.google.android.material.materialswitch.MaterialSwitch>(
            ColorRecipeBottomSheet.TAG_OPTICAL_FINISH_SWITCH
        )

        assertEquals(
            themedContext.getString(top.maary.darkbag.R.string.color_recipe_status_lut_active),
            statusView.text.toString()
        )
        assertEquals(true, opticalSwitch.isEnabled)
        assertEquals(true, opticalSwitch.isChecked)

        opticalSwitch.isChecked = false
        assertEquals(false, opticalFinishChangedTo)

        dialog.dismiss()
    }

    @Test
    fun testBindRecipeRow_StylizedDigitalFilmGetsActiveSquircleMorph() {
        val root = FrameLayout(themedContext)
        val binding = CameraUiContainerBinding.inflate(LayoutInflater.from(themedContext), root)
        val density = themedContext.resources.displayMetrics.density

        CameraBentoDeckView.bindRecipeRow(
            binding,
            "None",
            null,
            top.maary.darkbag.pipeline.model.DigitalEmulsionCatalog.ID_NOCTURNE
        )

        val logBtn = binding.bentoLogButton!!
        val lutBtn = binding.lutSwitcherButton
        assertEquals(
            themedContext.getString(top.maary.darkbag.R.string.camera_recipe_film_badge),
            logBtn.text.toString()
        )
        assertEquals(
            themedContext.getString(top.maary.darkbag.R.string.digital_film_style_silver_mono)
                .let { themedContext.getString(top.maary.darkbag.R.string.digital_film_style_nocturne) },
            lutBtn.text.toString()
        )
        // Stylized Digital Film gets active squircle morph (12dp radius, 1.5dp stroke) on BOTH tiles (Option 1B)
        assertEquals((12f * density).roundToInt(), logBtn.cornerRadius)
        assertEquals((1.5f * density).roundToInt(), logBtn.strokeWidth)
        assertEquals((12f * density).roundToInt(), lutBtn.cornerRadius)
        assertEquals((1.5f * density).roundToInt(), lutBtn.strokeWidth)
    }

    @Test
    fun testBindRecipeRow_NonDigitalFilmEngineShowsLogLutOff() {
        val root = FrameLayout(themedContext)
        val binding = CameraUiContainerBinding.inflate(LayoutInflater.from(themedContext), root)
        val density = themedContext.resources.displayMetrics.density

        CameraBentoDeckView.bindRecipeRow(
            binding = binding,
            targetLogName = "None",
            activeLutName = null,
            activeFilmPresetId = top.maary.darkbag.pipeline.model.DigitalEmulsionCatalog.ID_DEFAULT,
            isDigitalFilmEngine = false,
            isFilmRecipeStyled = false
        )

        val logBtn = binding.bentoLogButton!!
        val lutBtn = binding.lutSwitcherButton
        assertEquals(themedContext.getString(top.maary.darkbag.R.string.camera_recipe_log_off), logBtn.text.toString())
        assertEquals(themedContext.getString(top.maary.darkbag.R.string.camera_recipe_lut_off), lutBtn.text.toString())
        assertEquals((14f * density).roundToInt(), logBtn.cornerRadius)
        assertEquals(0, logBtn.strokeWidth)
        assertEquals(0, lutBtn.strokeWidth)
    }

    @Test
    fun testColorRecipeBottomSheet_SelectingSilverMonoEmitsParamsAndClearsLogLut() {
        var lastLog: String? = "F-Log2"
        var lastLut: String? = "ClassicChrome.cube"
        var selectedFilm: top.maary.darkbag.pipeline.model.DigitalFilmRecipe? = null

        val dialog = ColorRecipeBottomSheet.show(
            context = themedContext,
            lutManager = lutManager,
            initialLog = "F-Log2",
            initialLut = "ClassicChrome.cube",
            persistToPrefs = false,
            onFilmRecipeSelected = { recipe -> selectedFilm = recipe }
        ) { log, lut ->
            lastLog = log
            lastLut = lut
        }

        val contentView = dialog.findViewById<android.view.ViewGroup>(android.R.id.content)
            ?: dialog.window?.decorView as android.view.ViewGroup
        val tabFilm = contentView.findViewWithTag<android.view.View>(ColorRecipeBottomSheet.TAG_TAB_DIGITAL_FILM)
        tabFilm.performClick()

        // Find Silver Mono style button inside Digital Film panel and click it
        val panelFilm = contentView.findViewWithTag<android.view.ViewGroup>(ColorRecipeBottomSheet.TAG_PANEL_DIGITAL_FILM)
        panelFilm.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(1920, android.view.View.MeasureSpec.AT_MOST)
        )
        panelFilm.layout(0, 0, panelFilm.measuredWidth, panelFilm.measuredHeight)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        val buttons = mutableListOf<MaterialButton>()
        fun collectButtons(v: android.view.View) {
            if (v is MaterialButton) buttons.add(v)
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) collectButtons(v.getChildAt(i))
            }
        }
        collectButtons(panelFilm)
        val monoTitle = themedContext.getString(top.maary.darkbag.R.string.digital_film_style_silver_mono)
        val monoBtn = buttons.first { it.text.toString().startsWith(monoTitle) }
        monoBtn.performClick()

        assertEquals("None", lastLog)
        assertNull(lastLut)
        assertEquals(top.maary.darkbag.pipeline.model.DigitalEmulsionCatalog.findById("silver_mono").toRecipe(), selectedFilm)

        dialog.dismiss()
    }

    @Test
    fun testRecipeSelectionSession_PrintStyleAndCustomRecipeSync() {
        val session = ColorRecipeBottomSheet.RecipeSelectionSession(
            initialLog = "F-Log2",
            initialLut = "Test.cube",
            lutManager = lutManager
        )
        assertTrue(session.selectDigitalFilm("amber"))
        assertEquals("amber", session.currentFilmPresetId)
        assertEquals(
            top.maary.darkbag.pipeline.model.DigitalEmulsionCatalog.findById("amber").defaultPrintStyleId,
            session.currentPrintStyleId
        )

        assertTrue(session.selectPrintStyle("deep_print"))
        assertEquals("deep_print", session.currentPrintStyleId)
        assertEquals("amber", session.currentFilmPresetId)

        val custom = top.maary.darkbag.pipeline.model.DigitalFilmRecipe.forEmulsion("nocturne").copy(
            printStyleId = "crisp",
            emulsionOverrides = top.maary.darkbag.pipeline.model.EmulsionOverrides(exposureRatingEv = 1.0f)
        )
        assertTrue(session.selectCustomRecipe(custom))
        assertEquals(custom.clamped(), session.currentFilmRecipe)
        assertEquals("None", session.currentLog)
        assertNull(session.currentLut)
    }
}
