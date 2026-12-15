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
import top.maary.darkbag.models.ColorLook
import top.maary.darkbag.models.FilmRecipe
import top.maary.darkbag.models.FilmStock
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

        // When both Log and LUT are None or null -> Standard mode
        CameraBentoDeckView.bindRecipeRow(binding, "None", null)

        val logBtn = binding.bentoLogButton!!
        val lutBtn = binding.lutSwitcherButton

        assertEquals(themedContext.getString(R.string.recipe_mode_standard), logBtn.text.toString())
        assertEquals("Sony Uchimura", lutBtn.text.toString())

        // Inactive styling: 14dp radius, strokeWidth = 0
        assertEquals((14f * density).roundToInt(), logBtn.cornerRadius)
        assertEquals(0, logBtn.strokeWidth)
        assertEquals((14f * density).roundToInt(), lutBtn.cornerRadius)
        assertEquals(0, lutBtn.strokeWidth)

        // When activeLutName is explicitly string "None" -> still Standard mode
        CameraBentoDeckView.bindRecipeRow(binding, "None", "None")
        assertEquals(themedContext.getString(R.string.recipe_mode_standard), logBtn.text.toString())
        assertEquals("Sony Uchimura", lutBtn.text.toString())
        assertEquals(0, lutBtn.strokeWidth)

        // When explicitly in LogLut mode with unset Log and LUT -> Log: Off / LUT: Off
        CameraBentoDeckView.bindRecipeRow(binding, ColorLook.LogLut("None", null))
        assertEquals(themedContext.getString(R.string.camera_recipe_log_off), logBtn.text.toString())
        assertEquals(themedContext.getString(R.string.camera_recipe_lut_off), lutBtn.text.toString())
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
    fun testBindRecipeRow_FilmRecipeActiveDisplaysFilmAndStockWithSquircleMorph() {
        val root = FrameLayout(themedContext)
        val binding = CameraUiContainerBinding.inflate(LayoutInflater.from(themedContext), root)
        val density = themedContext.resources.displayMetrics.density

        val recipe = top.maary.darkbag.models.FilmRecipe(stock = top.maary.darkbag.models.FilmStock.STANDARD)
        CameraBentoDeckView.bindRecipeRow(binding, "None", null, recipe)

        val logBtn = binding.bentoLogButton!!
        val lutBtn = binding.lutSwitcherButton

        assertEquals(themedContext.getString(R.string.recipe_mode_film), logBtn.text.toString())
        assertEquals(themedContext.getString(R.string.film_stock_standard), lutBtn.text.toString())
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

        // Viewer/Playground opens sheet with Standard ColorLook
        var selectedLookResult: ColorLook? = null

        val dialog = ColorRecipeBottomSheet.show(
            context = themedContext,
            lutManager = lutManager,
            initialLook = ColorLook.Standard()
        ) { look ->
            selectedLookResult = look
        }

        // Camera preferences must remain completely untouched!
        assertEquals("F-Log2", repo.current().targetLog)
        assertEquals("Fuji_ProNeg.cube", repo.current().activeLut)

        // Dismiss sheet
        dialog.dismiss()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        // When dismissed without user modification, callback is NOT invoked, preventing false edit state in viewer
        assertNull(selectedLookResult)

        // Camera preferences are still strictly untouched after dismissal!
        assertEquals("F-Log2", repo.current().targetLog)
        assertEquals("Fuji_ProNeg.cube", repo.current().activeLut)
    }

    @Test
    fun testColorRecipeBottomSheet_SelectingLogNoneResetsIncompatibleLut() {
        // Create an F-Log2 exclusive LUT
        val fLogFile = File(lutManager.lutDir, "Fuji_Classic.cube").apply { writeText("LUT_3D_SIZE 2\n0 0 0\n1 1 1") }
        lutManager.setAssociatedLog(fLogFile.name, "F-Log2")

        var lastLook: ColorLook = ColorLook.LogLut("F-Log2", "Fuji_Classic.cube")

        val dialog = ColorRecipeBottomSheet.show(
            context = themedContext,
            lutManager = lutManager,
            initialLook = lastLook
        ) { look ->
            lastLook = look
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
        assertEquals(ColorLook.LogLut("None", null), lastLook)

        dialog.dismiss()
        assertEquals(ColorLook.LogLut("None", null), lastLook)
    }

    @Test
    fun testColorRecipeBottomSheet_ResetButtonResetsAllToNone() {
        var lastLook: ColorLook = ColorLook.LogLut("F-Log2", "SomeLut.cube")

        val dialog = ColorRecipeBottomSheet.show(
            context = themedContext,
            lutManager = lutManager,
            initialLook = lastLook
        ) { look ->
            lastLook = look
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

        assertTrue(lastLook is ColorLook.Standard)

        dialog.dismiss()
        assertTrue(lastLook is ColorLook.Standard)
    }

    @Test
    fun testColorRecipeBottomSheet_DismissWithoutModificationDoesNotEmitCallback() {
        var callbackInvocationCount = 0

        val dialog = ColorRecipeBottomSheet.show(
            context = themedContext,
            lutManager = lutManager,
            initialLook = ColorLook.LogLut("F-Log2", "SomeLut.cube")
        ) { _ ->
            callbackInvocationCount++
        }

        // User does not click anything and simply dismisses the sheet
        dialog.dismiss()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        // Callback must NOT be invoked when user only viewed without modifying
        assertEquals(0, callbackInvocationCount)
    }

    @Test
    fun testColorRecipeBottomSheet_SelectingModernFilmEmitsModernFilmWithoutTouchingCameraPrefs() {
        val repo = SettingsRepository.getInstance(themedContext)
        repo.edit {
            this[PreferenceKeys.TARGET_LOG] = "F-Log2"
            this[PreferenceKeys.ACTIVE_LUT] = "Fuji_ProNeg.cube"
        }

        var emittedLook: ColorLook? = null
        val dialog = ColorRecipeBottomSheet.show(
            context = themedContext,
            lutManager = lutManager,
            initialLook = ColorLook.Standard(),
            persistToPrefs = false
        ) { look ->
            emittedLook = look
        }

        val contentView = dialog.findViewById<android.view.ViewGroup>(android.R.id.content)
            ?: dialog.window?.decorView as android.view.ViewGroup
        val buttons = mutableListOf<MaterialButton>()
        fun findButtons(view: android.view.View) {
            if (view is MaterialButton) buttons.add(view)
            if (view is android.view.ViewGroup) {
                for (i in 0 until view.childCount) findButtons(view.getChildAt(i))
            }
        }
        findButtons(contentView)

        val warmStockBtn = buttons.firstOrNull { it.tag == FilmStock.WARM }
        org.junit.Assert.assertNotNull("Warm film stock button should exist", warmStockBtn)
        warmStockBtn!!.performClick()

        assertTrue(emittedLook is ColorLook.ModernFilm)
        assertEquals(FilmStock.WARM, (emittedLook as ColorLook.ModernFilm).recipe.stock)
        assertEquals("F-Log2", repo.current().targetLog)
        assertEquals("Fuji_ProNeg.cube", repo.current().activeLut)
        dialog.dismiss()
    }
}
