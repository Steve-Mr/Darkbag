package top.maary.darkbag.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.maary.darkbag.pipeline.model.RenderRecipe
import top.maary.darkbag.processor.ColorProcessor

class FilmRecipeTest {

    @Test
    fun `toFloatArray and fromFloatArray roundtrip preserves all fields and clamps bounds`() {
        val recipe = FilmRecipe(
            stock = FilmStock.NIGHT,
            viewMode = FilmViewMode.NEGATIVE,
            grainScale = 1.45f,
            halationScale = 1.80f,
            exposureEv = -0.75f
        )
        val arr = recipe.toFloatArray()
        assertEquals(8, arr.size)
        assertEquals(FilmStock.NIGHT.internalPaperIndex.toFloat(), arr[1], 1e-5f)
        val parsed = FilmRecipe.fromFloatArray(arr)
        assertEquals(FilmStock.NIGHT, parsed.stock)
        assertEquals(FilmViewMode.NEGATIVE, parsed.viewMode)
        assertEquals(1.45f, parsed.grainScale, 1e-5f)
        assertEquals(1.80f, parsed.halationScale, 1e-5f)
        assertEquals(-0.75f, parsed.exposureEv, 1e-5f)
    }

    @Test
    fun `fromFloatArray handles null, short, legacy, and out-of-range inputs safely`() {
        val def = FilmRecipe.fromFloatArray(null)
        assertEquals(FilmStock.STANDARD, def.stock)
        assertEquals(FilmViewMode.POSITIVE, def.viewMode)

        // Legacy stock index 7 (old silver_mono_400) safely falls back to versatile default STANDARD
        assertEquals(FilmStock.STANDARD, FilmStock.fromIndex(7))

        val clamped = FilmRecipe.fromFloatArray(
            floatArrayOf(99f, -5f, 9f, 5.0f, -1.0f, 0.2f, 99f, 10.0f)
        )
        assertEquals(FilmStock.STANDARD, clamped.stock)
        assertEquals(FilmViewMode.POSITIVE, clamped.viewMode)
        assertEquals(2.0f, clamped.grainScale, 1e-5f)
        assertEquals(0.0f, clamped.halationScale, 1e-5f)
        assertEquals(3.0f, clamped.exposureEv, 1e-5f)
    }

    @Test
    fun `existing domain models remain backwards-compatible with null filmRecipe`() {
        val rr = RenderRecipe()
        assertNull(rr.filmRecipe)
        assertEquals(2, rr.colorEngineMode)

        val ec = EditConfig()
        assertNull(ec.filmRecipe)

        val sp = ScenePreset(id = "test")
        assertNull(sp.filmRecipe)

        assertEquals(4, ColorProcessor.COLOR_ENGINE_C41_FILM)
    }

    @Test
    fun `all 6 modern film stocks map to valid label resources and internal papers`() {
        assertEquals(6, FilmStock.entries.size)
        FilmStock.entries.forEach {
            assertTrue(it.labelResId() != 0)
            assertTrue(it.internalPaperIndex in 0..3)
        }
    }

    @Test
    fun `DarkbagPreferences toFilmRecipe preserves defaults and bounds`() {
        val defPrefs = top.maary.darkbag.repository.DarkbagPreferences()
        assertEquals(FilmStock.STANDARD, defPrefs.toFilmRecipe().stock)

        val prefs = top.maary.darkbag.repository.DarkbagPreferences(
            filmModeEnabled = true,
            filmStockIndex = FilmStock.WARM.index,
            filmGrainScale = 1.3f,
            filmHalationScale = 0.6f
        )
        val fr = prefs.toFilmRecipe()
        assertEquals(FilmStock.WARM, fr.stock)
        assertEquals(1.3f, fr.grainScale, 1e-5f)
        assertEquals(0.6f, fr.halationScale, 1e-5f)
        assertEquals(ColorLook.Everyday.ID, prefs.colorEngineMode)
    }
}
