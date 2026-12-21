package top.maary.darkbag.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.bottomsheet.BottomSheetDialog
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
    fun testBindRecipeRow_LegacyEngineAndExplicitOffRemainDistinct() {
        val root = FrameLayout(themedContext)
        val binding = CameraUiContainerBinding.inflate(LayoutInflater.from(themedContext), root)
        val density = themedContext.resources.displayMetrics.density

        // When both Log and LUT are None or null -> Standard mode
        CameraBentoDeckView.bindRecipeRow(binding, "None", null)

        val category = binding.cameraLookCategory!!
        val name = binding.cameraLookName!!
        val lookCard = binding.lutSwitcherButton

        assertEquals(themedContext.getString(R.string.recipe_mode_standard), category.text.toString())
        assertEquals("Sony Uchimura", name.text.toString())
        assertEquals(14f * density, lookCard.radius, 0.5f)
        assertEquals(0, lookCard.strokeWidth)

        // When activeLutName is explicitly string "None" -> still Standard mode
        CameraBentoDeckView.bindRecipeRow(binding, "None", "None")
        assertEquals(themedContext.getString(R.string.recipe_mode_standard), category.text.toString())
        assertEquals("Sony Uchimura", name.text.toString())
        assertEquals(0, lookCard.strokeWidth)

        // When explicitly in LogLut mode with unset Log and LUT -> Log: Off / LUT: Off (resting)
        CameraBentoDeckView.bindRecipeRow(binding, ColorLook.LogLut("None", null))
        assertEquals(themedContext.getString(R.string.camera_recipe_log_off), category.text.toString())
        assertEquals(themedContext.getString(R.string.camera_recipe_lut_off), name.text.toString())
        assertEquals(0, lookCard.strokeWidth)
    }

    @Test
    fun testBindRecipeRow_ActiveStateReflectsLabelsAndSquircleMorph() {
        val root = FrameLayout(themedContext)
        val binding = CameraUiContainerBinding.inflate(LayoutInflater.from(themedContext), root)
        val density = themedContext.resources.displayMetrics.density

        // When Log is F-Log2 and LUT is ClassicChrome.cube
        CameraBentoDeckView.bindRecipeRow(binding, "F-Log2", "ClassicChrome.cube")

        val category = binding.cameraLookCategory!!
        val name = binding.cameraLookName!!
        val lookCard = binding.lutSwitcherButton

        assertEquals("F-Log2", category.text.toString())
        assertEquals("ClassicChrome", name.text.toString())
        assertEquals("F-Log2, ClassicChrome", lookCard.contentDescription)
        assertEquals(10f * density, lookCard.radius, 0.5f)
        assertEquals((1.5f * density).roundToInt(), lookCard.strokeWidth)
        assertTrue(lookCard.isSelected)

        CameraBentoDeckView.bindRecipeRow(binding, ColorLook.Everyday)
        assertEquals(themedContext.getString(R.string.color_look_label), category.text.toString())
        assertEquals(themedContext.getString(R.string.look_everyday), name.text.toString())
        assertEquals(14f * density, lookCard.radius, 0.5f)
        assertEquals(0, lookCard.strokeWidth)
        assertFalse(lookCard.isSelected)
    }

    @Test
    fun testBindRecipeRow_FilmRecipeActiveDisplaysFilmAndStockWithSquircleMorph() {
        val root = FrameLayout(themedContext)
        val binding = CameraUiContainerBinding.inflate(LayoutInflater.from(themedContext), root)
        val density = themedContext.resources.displayMetrics.density

        val recipe = top.maary.darkbag.models.FilmRecipe(stock = top.maary.darkbag.models.FilmStock.STANDARD)
        CameraBentoDeckView.bindRecipeRow(binding, "None", null, recipe)

        val category = binding.cameraLookCategory!!
        val name = binding.cameraLookName!!
        val lookCard = binding.lutSwitcherButton

        assertEquals(themedContext.getString(R.string.recipe_mode_film), category.text.toString())
        assertEquals(themedContext.getString(R.string.film_stock_standard), name.text.toString())
        assertEquals(10f * density, lookCard.radius, 0.5f)
        assertEquals((1.5f * density).roundToInt(), lookCard.strokeWidth)
        assertTrue(lookCard.isSelected)
    }

    // A hidden stock or a collapsed section must not be clickable in these tests.
    private fun BottomSheetDialog.visibleLabels(): List<TextView> {
        val labels = mutableListOf<TextView>()
        fun collect(view: View) {
            if (view.visibility != View.VISIBLE) return
            if (view is TextView) labels.add(view)
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) collect(view.getChildAt(index))
            }
        }
        collect(checkNotNull(findViewById<ViewGroup>(android.R.id.content)))
        return labels
    }

    private fun BottomSheetDialog.button(label: Int): MaterialButton =
        visibleLabels().filterIsInstance<MaterialButton>().single {
            it.text.toString() == themedContext.getString(label)
        }

    @Test
    fun legacyEnginesAreReadOnlyAndBrowsingDoesNotReplaceTheLook() {
        val repo = SettingsRepository.getInstance(themedContext)
        repo.edit { this[PreferenceKeys.TARGET_LOG] = "F-Log2" }
        val original = repo.current()
        val events = mutableListOf<ColorLook>()
        val engineNames = (0..3).map { ColorLook.Standard.engineDisplayName(it) }
        for (id in 0..3) {
            val dialog = ColorRecipeBottomSheet.show(
                context = themedContext,
                lutManager = lutManager,
                initialLook = ColorLook.Standard(id)
            ) { events.add(it) }
            val current = themedContext.getString(R.string.recipe_current_legacy, engineNames[id])
            val labels = dialog.visibleLabels()
            assertTrue(labels.any { it.text.toString() == current && !it.isClickable })
            assertFalse(labels.filterIsInstance<MaterialButton>().any { it.text.toString() in engineNames })
            assertFalse(dialog.button(R.string.look_everyday).isSelected)
            assertFalse(dialog.button(R.string.look_film_standard).isSelected)
            dialog.button(R.string.recipe_more_styles).performClick()
            dialog.button(R.string.recipe_mode_log_lut).performClick()
            assertTrue(dialog.visibleLabels().any { it.text.toString() == current })
            dialog.dismiss()
            assertTrue(events.isEmpty())
            assertEquals(original.targetLog, repo.current().targetLog)
            assertEquals(original.colorEngineMode, repo.current().colorEngineMode)
            assertEquals(original.filmModeEnabled, repo.current().filmModeEnabled)
        }
    }

    @Test
    fun primaryChoicesSelectEverydayAndFilmStandardDirectly() {
        val events = mutableListOf<ColorLook>()
        val dialog = ColorRecipeBottomSheet.show(
            context = themedContext,
            lutManager = lutManager,
            initialLook = ColorLook.Everyday,
            persistToPrefs = false
        ) { events.add(it) }
        val everyday = dialog.button(R.string.look_everyday)
        val filmStandard = dialog.button(R.string.look_film_standard)
        assertTrue(everyday.isSelected)
        assertFalse(filmStandard.isSelected)
        assertFalse(dialog.visibleLabels().any { it.tag == FilmStock.WARM })
        filmStandard.performClick()
        assertEquals(ColorLook.ModernFilm(FilmRecipe(stock = FilmStock.STANDARD)), events.single())
        assertTrue(filmStandard.isSelected)
        assertFalse(everyday.isSelected)
        assertTrue(dialog.visibleLabels().any { it.text.toString() == themedContext.getString(R.string.film_slider_grain) })
        everyday.performClick()
        assertTrue(everyday.isSelected)
        assertFalse(filmStandard.isSelected)
        assertEquals(ColorLook.Everyday, events.last())
        dialog.dismiss()
        assertEquals(2, events.size)
    }

    @Test
    fun openingLogWhileUsingFilmDoesNotApplyItUntilACurveIsChosen() {
        val events = mutableListOf<ColorLook>()
        val dialog = ColorRecipeBottomSheet.show(
            context = themedContext,
            lutManager = lutManager,
            initialLook = ColorLook.ModernFilm(FilmRecipe(stock = FilmStock.NIGHT)),
            persistToPrefs = false
        ) { events.add(it) }
        assertTrue(dialog.button(R.string.film_stock_night).isSelected)
        val looksCategory = dialog.button(R.string.recipe_category_looks)
        val logCategory = dialog.button(R.string.recipe_mode_log_lut)
        assertTrue(looksCategory.isChecked)
        logCategory.performClick()
        assertTrue(events.isEmpty())
        assertFalse(dialog.visibleLabels().any { it.tag is FilmStock || it.tag == ColorLook.Everyday })
        looksCategory.performClick()
        assertTrue(dialog.button(R.string.film_stock_night).isSelected)
        logCategory.performClick()
        assertTrue(events.isEmpty())
        val curve = PreferenceKeys.LOG_CURVES.first { it != "None" }
        dialog.visibleLabels().single { it.tag == curve }.performClick()
        assertEquals(ColorLook.LogLut(curve, null), events.single())
        assertTrue(logCategory.isChecked)
        dialog.button(R.string.recipe_reset).performClick()
        assertTrue(looksCategory.isChecked)
        assertTrue(dialog.button(R.string.look_everyday).isSelected)
        assertEquals(listOf(ColorLook.LogLut(curve, null), ColorLook.Everyday), events)
        dialog.dismiss()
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

        dialog.visibleLabels().single { it.tag == "None" }.performClick()

        // An empty recipe cannot silently select one of the legacy engines.
        assertEquals(ColorLook.Everyday, lastLook)

        dialog.dismiss()
        assertEquals(ColorLook.Everyday, lastLook)
    }

    @Test
    fun testColorRecipeBottomSheet_ResetExplicitlySelectsEveryday() {
        var lastLook: ColorLook = ColorLook.LogLut("F-Log2", "SomeLut.cube")

        val dialog = ColorRecipeBottomSheet.show(
            context = themedContext,
            lutManager = lutManager,
            initialLook = lastLook
        ) { look ->
            lastLook = look
        }

        dialog.button(R.string.recipe_reset).performClick()
        assertEquals(ColorLook.Everyday, lastLook)
        assertTrue(dialog.button(R.string.recipe_category_looks).isChecked)
        assertTrue(dialog.button(R.string.look_everyday).isSelected)

        dialog.dismiss()
        assertEquals(ColorLook.Everyday, lastLook)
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

        assertFalse(dialog.visibleLabels().any { it.tag == FilmStock.WARM })
        dialog.button(R.string.recipe_more_styles).performClick()
        val alternatives = dialog.visibleLabels().mapNotNull { it.tag as? FilmStock }
            .filterNot { it == FilmStock.STANDARD }
        assertEquals(listOf(FilmStock.WARM, FilmStock.VIVID, FilmStock.NIGHT, FilmStock.SOFT, FilmStock.MONO), alternatives)
        assertNull(emittedLook)
        dialog.button(R.string.film_stock_warm).performClick()

        assertTrue(emittedLook is ColorLook.ModernFilm)
        assertEquals(FilmStock.WARM, (emittedLook as ColorLook.ModernFilm).recipe.stock)
        assertTrue(dialog.button(R.string.film_stock_warm).isSelected)
        assertEquals("F-Log2", repo.current().targetLog)
        assertEquals("Fuji_ProNeg.cube", repo.current().activeLut)
        dialog.dismiss()
    }

    @Test
    fun testColorRecipeBottomSheet_UsesDistinctSemanticTrayColors() {
        val primaryContainer = com.google.android.material.color.MaterialColors.getColor(
            themedContext, com.google.android.material.R.attr.colorPrimaryContainer, 0
        )
        val tertiaryContainer = com.google.android.material.color.MaterialColors.getColor(
            themedContext, com.google.android.material.R.attr.colorTertiaryContainer, 0
        )
        val secondaryContainer = com.google.android.material.color.MaterialColors.getColor(
            themedContext, com.google.android.material.R.attr.colorSecondaryContainer, 0
        )

        val dialog = ColorRecipeBottomSheet.show(
            context = themedContext,
            lutManager = lutManager,
            initialLook = ColorLook.Everyday,
            persistToPrefs = false
        ) {}
        val everydayTrayBg = ((dialog.button(R.string.look_everyday).parent as View).parent as View).background as android.graphics.drawable.GradientDrawable
        assertEquals(primaryContainer, everydayTrayBg.color?.defaultColor)

        dialog.button(R.string.look_film_standard).performClick()
        assertEquals(tertiaryContainer, everydayTrayBg.color?.defaultColor)

        dialog.button(R.string.recipe_mode_log_lut).performClick()
        val logCurveView = dialog.visibleLabels().single { it.tag == "None" } as MaterialButton
        assertEquals((48 * themedContext.resources.displayMetrics.density).roundToInt(), logCurveView.minHeight)
        val logTray = ((logCurveView.parent as View).parent as View).parent as View
        val logTrayBg = logTray.background as android.graphics.drawable.GradientDrawable
        assertEquals(secondaryContainer, logTrayBg.color?.defaultColor)
        dialog.dismiss()

        val legacyDialog = ColorRecipeBottomSheet.show(
            context = themedContext,
            lutManager = lutManager,
            initialLook = ColorLook.Standard(2),
            persistToPrefs = false
        ) {}
        val surfaceContainerHigh = com.google.android.material.color.MaterialColors.getColor(
            themedContext, com.google.android.material.R.attr.colorSurfaceContainerHigh, 0
        )
        val legacyTrayBg = ((legacyDialog.button(R.string.look_everyday).parent as View).parent as View).background as android.graphics.drawable.GradientDrawable
        assertEquals(surfaceContainerHigh, legacyTrayBg.color?.defaultColor)
        legacyDialog.dismiss()
    }

    @Test
    fun testColorRecipeBottomSheet_UsesVisualSwatchCardsWithBorderlessHeroFillsAndSliders() {
        val primary = com.google.android.material.color.MaterialColors.getColor(
            themedContext, android.R.attr.colorPrimary, 0
        )
        val tertiary = com.google.android.material.color.MaterialColors.getColor(
            themedContext, com.google.android.material.R.attr.colorTertiary, 0
        )
        val events = mutableListOf<ColorLook>()
        val dialog = ColorRecipeBottomSheet.show(
            context = themedContext,
            lutManager = lutManager,
            initialLook = ColorLook.Everyday,
            persistToPrefs = false
        ) { events.add(it) }

        val everyday = dialog.button(R.string.look_everyday)
        assertTrue(everyday is top.maary.darkbag.ui.bento.LookSwatchTileButton)
        assertEquals(0, everyday.strokeWidth)
        assertEquals(primary, everyday.backgroundTintList?.defaultColor)

        // Draw onto canvas to confirm zero runtime drawing errors
        everyday.measure(
            View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(140, View.MeasureSpec.EXACTLY)
        )
        everyday.layout(0, 0, 320, 140)
        val bmp = android.graphics.Bitmap.createBitmap(320, 140, android.graphics.Bitmap.Config.ARGB_8888)
        everyday.draw(android.graphics.Canvas(bmp))
        bmp.recycle()

        // Switch to Film Standard -> borderless tertiary Hero fill + compact discrete grain/halation controls (zero Sliders)
        val filmBtn = dialog.button(R.string.look_film_standard)
        assertTrue(filmBtn is top.maary.darkbag.ui.bento.LookSwatchTileButton)
        filmBtn.performClick()
        assertEquals(0, filmBtn.strokeWidth)
        assertEquals(tertiary, filmBtn.backgroundTintList?.defaultColor)

        fun collectSliders(view: View, out: MutableList<com.google.android.material.slider.Slider>) {
            if (view.visibility != View.VISIBLE) return
            if (view is com.google.android.material.slider.Slider) out.add(view)
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) collectSliders(view.getChildAt(i), out)
            }
        }
        val colorSliders = mutableListOf<com.google.android.material.slider.Slider>()
        collectSliders(checkNotNull(dialog.findViewById(android.R.id.content)), colorSliders)
        assertEquals(0, colorSliders.size)

        val grainOff = dialog.button(R.string.film_grain_off)
        val grainSubtle = dialog.button(R.string.film_grain_subtle)
        val grainStandard = dialog.button(R.string.film_grain_standard)
        val halationBtn = dialog.button(R.string.film_slider_halation)
        assertEquals(View.VISIBLE, grainOff.visibility)
        assertEquals(View.VISIBLE, grainSubtle.visibility)
        assertEquals(View.VISIBLE, grainStandard.visibility)
        assertEquals(View.VISIBLE, halationBtn.visibility)

        grainSubtle.performClick()
        assertEquals(0.55f, (events.last() as ColorLook.ModernFilm).recipe.grainScale, 0.001f)

        val beforeHalation = (events.last() as ColorLook.ModernFilm).recipe.halationScale
        halationBtn.performClick()
        val afterHalation = (events.last() as ColorLook.ModernFilm).recipe.halationScale
        assertTrue(beforeHalation != afterHalation)

        // Switch to Mono film -> Halation toggle hidden, grain buttons still visible
        dialog.button(R.string.recipe_more_styles).performClick()
        dialog.button(R.string.film_stock_mono).performClick()
        assertEquals(View.GONE, halationBtn.visibility)
        assertEquals(View.VISIBLE, grainSubtle.visibility)

        dialog.dismiss()
    }
}
