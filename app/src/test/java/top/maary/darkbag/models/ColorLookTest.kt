package top.maary.darkbag.models

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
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
import top.maary.darkbag.fragments.RawVideoExportSheet
import top.maary.darkbag.processor.ColorProcessor
import top.maary.darkbag.repository.DarkbagPreferences
import top.maary.darkbag.utils.LutManager
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ColorLookTest {

    private lateinit var themedContext: Context
    private lateinit var lutManager: LutManager

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        themedContext = android.view.ContextThemeWrapper(app, R.style.AppTheme)
        lutManager = LutManager(themedContext)
        lutManager.lutDir.listFiles()?.forEach { it.delete() }
    }

    @Test
    fun everydayIsAnIndependentPersistedLookNotAUserLut() {
        val look = ColorLook.Everyday
        assertEquals(look, DarkbagPreferences().toColorLook())
        val edit = EditConfig(log = "F-Log2", lut = "old.cube", filmRecipe = FilmRecipe()).withColorLook(look)
        assertEquals(5, edit.colorEngineMode)
        assertEquals("None", edit.log)
        assertEquals("None", edit.lut)
        assertNull(edit.filmRecipe)
        assertEquals(look, edit.toColorLook())
        val native = look.toNativeParams(themedContext, lutManager)
        assertEquals(3, native.targetLogIndex)
        assertEquals("builtin://everyday-v1", native.lutPath)
        assertNull(native.filmParams)
        assertTrue(lutManager.getLuts().isEmpty())
        assertEquals(look, RawVideoExportSheet.resolveLook(null, null, null))
        for (mode in 0..3) {
            val stored = ImageGroup("legacy", editConfig = EditConfig(colorEngineMode = mode))
            assertEquals(ColorLook.Standard(mode), RawVideoExportSheet.resolveLook(stored, "None", null))
        }
    }

    @Test
    fun editConfig_roundTripAllColorLookVariants() {
        val standard = ColorLook.Standard(engineMode = 1)
        val stdCfg = EditConfig().withColorLook(standard)
        assertEquals(1, stdCfg.colorEngineMode)
        assertEquals("None", stdCfg.log)
        assertEquals("None", stdCfg.lut)
        assertNull(stdCfg.filmRecipe)
        assertEquals(standard, stdCfg.toColorLook())

        val filmRecipe = FilmRecipe(stock = FilmStock.WARM, grainScale = 0.55f, halationScale = 0.0f)
        val film = ColorLook.ModernFilm(filmRecipe)
        val filmCfg = EditConfig().withColorLook(film)
        assertEquals(ColorProcessor.COLOR_ENGINE_C41_FILM, filmCfg.colorEngineMode)
        assertEquals("None", filmCfg.log)
        assertEquals("None", filmCfg.lut)
        assertEquals(filmRecipe, filmCfg.filmRecipe)
        assertEquals(film, filmCfg.toColorLook())

        val logLut = ColorLook.LogLut(logCurve = "F-Log2", lutFileName = "Classic.cube")
        val logLutCfg = EditConfig(colorEngineMode = 3).withColorLook(logLut)
        assertEquals(3, logLutCfg.colorEngineMode)
        assertEquals("F-Log2", logLutCfg.log)
        assertEquals("Classic.cube", logLutCfg.lut)
        assertNull(logLutCfg.filmRecipe)
        assertEquals(logLut, logLutCfg.toColorLook())
    }

    @Test
    fun preferences_toColorLookPrioritizesLogLutThenFilmThenStandard() {
        val stdPrefs = DarkbagPreferences(colorEngineMode = 2, filmModeEnabled = false)
        assertEquals(ColorLook.Standard(2), stdPrefs.toColorLook())

        val filmPrefs = DarkbagPreferences(
            filmModeEnabled = true,
            filmStockIndex = FilmStock.NIGHT.index,
            filmGrainScale = 0.55f,
            filmHalationScale = 0.0f
        )
        assertEquals(
            ColorLook.ModernFilm(
                FilmRecipe(stock = FilmStock.NIGHT, grainScale = 0.55f, halationScale = 0.0f)
            ),
            filmPrefs.toColorLook()
        )

        val logPrefs = filmPrefs.copy(targetLog = "V-Log", activeLut = "Cinestill.cube")
        assertEquals(ColorLook.LogLut("V-Log", "Cinestill.cube"), logPrefs.toColorLook())
    }

    @Test
    fun requiresJpgOutput_matchesAllColorLookVariants() {
        assertFalse(ColorLook.Standard().requiresJpgOutput)
        assertFalse(ColorLook.LogLut("None", null).requiresJpgOutput)
        assertTrue(ColorLook.LogLut("F-Log2", null).requiresJpgOutput)
        assertTrue(ColorLook.LogLut("None", "Fuji.cube").requiresJpgOutput)
        assertTrue(ColorLook.ModernFilm(FilmRecipe(FilmStock.STANDARD)).requiresJpgOutput)
    }

    @Test
    fun toBentoBadge_formatsLocalizedTelemetryForAllVariants() {
        val stdBadge = ColorLook.Standard(2).toBentoBadge(themedContext)
        assertEquals(themedContext.getString(R.string.recipe_mode_standard), stdBadge.primarySlotText)
        assertEquals("Sony Uchimura", stdBadge.secondarySlotText)
        assertFalse(stdBadge.isPrimaryActive)
        assertFalse(stdBadge.isSecondaryActive)
        assertFalse(stdBadge.isActive)

        val filmicBadge = ColorLook.Standard(1).toBentoBadge(themedContext)
        assertEquals(themedContext.getString(R.string.recipe_mode_standard), filmicBadge.primarySlotText)
        assertEquals("Natural Filmic", filmicBadge.secondarySlotText)

        val emptyLogLutBadge = ColorLook.LogLut("None", null).toBentoBadge(themedContext)
        assertEquals(themedContext.getString(R.string.camera_recipe_log_off), emptyLogLutBadge.primarySlotText)
        assertEquals(themedContext.getString(R.string.camera_recipe_lut_off), emptyLogLutBadge.secondarySlotText)
        assertFalse(emptyLogLutBadge.isActive)

        val filmBadge = ColorLook.ModernFilm(FilmRecipe(FilmStock.VIVID)).toBentoBadge(themedContext)
        assertEquals(themedContext.getString(R.string.recipe_mode_film), filmBadge.primarySlotText)
        assertEquals(themedContext.getString(R.string.film_stock_vivid), filmBadge.secondarySlotText)
        assertEquals(themedContext.getString(R.string.recipe_mode_film), filmBadge.compactHeader)
        assertEquals(themedContext.getString(R.string.film_stock_vivid), filmBadge.compactValue)
        assertTrue(filmBadge.isActive)

        val logLutBadge = ColorLook.LogLut("F-Log2", "ClassicChrome.cube").toBentoBadge(themedContext)
        assertEquals("F-Log2", logLutBadge.primarySlotText)
        assertEquals("ClassicChrome", logLutBadge.secondarySlotText)
        assertEquals(themedContext.getString(R.string.color_look_lut_label), logLutBadge.compactHeader)
        assertEquals("ClassicChrome", logLutBadge.compactValue)
        assertTrue(logLutBadge.isActive)
    }

    @Test
    fun toNativeParams_resolvesAllVariants() {
        val stdParams = ColorLook.Standard(engineMode = 1).toNativeParams(themedContext, lutManager)
        assertEquals(1, stdParams.colorEngineMode)
        assertEquals(0, stdParams.targetLogIndex)
        assertNull(stdParams.lutPath)
        assertNull(stdParams.filmParams)

        val recipe = FilmRecipe(stock = FilmStock.MONO, grainScale = 0.55f, halationScale = 0.0f)
        val filmParams = ColorLook.ModernFilm(recipe).toNativeParams(themedContext, lutManager)
        assertEquals(ColorProcessor.COLOR_ENGINE_C41_FILM, filmParams.colorEngineMode)
        assertEquals(0, filmParams.targetLogIndex)
        assertNull(filmParams.lutPath)
        assertArrayEquals(recipe.toFloatArray(), filmParams.filmParams!!, 1e-5f)

        val lutFile = File(lutManager.lutDir, "TestGrade.cube").apply { writeText("LUT_3D_SIZE 2\n") }
        val logLutParams = ColorLook.LogLut("V-Log", lutFile.name).toNativeParams(themedContext, lutManager, fallbackStandardEngine = 3)
        assertEquals(3, logLutParams.colorEngineMode)
        assertTrue(logLutParams.targetLogIndex > 0)
        assertEquals(lutFile.absolutePath, logLutParams.lutPath)
        assertNull(logLutParams.filmParams)
    }
}
