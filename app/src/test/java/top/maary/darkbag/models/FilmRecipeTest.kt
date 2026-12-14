package top.maary.darkbag.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.maary.darkbag.pipeline.model.RenderRecipe
import top.maary.darkbag.processor.ColorProcessor

class FilmRecipeTest {

    @Test
    fun `toFloatArray and fromFloatArray roundtrip preserves all fields and clamps bounds`() {
        val recipe = FilmRecipe(
            stock = FilmStock.KODAK_VISION3_500T,
            paper = FilmPaper.KODAK_2383,
            viewMode = FilmViewMode.NEGATIVE,
            grainScale = 1.45f,
            halationScale = 1.80f,
            scannerAuto = true,
            lensCharacter = FilmLensCharacter.SLR_35MM,
            exposureEv = -0.75f
        )
        val arr = recipe.toFloatArray()
        assertEquals(8, arr.size)
        val parsed = FilmRecipe.fromFloatArray(arr)
        assertEquals(FilmStock.KODAK_VISION3_500T, parsed.stock)
        assertEquals(FilmPaper.KODAK_2383, parsed.paper)
        assertEquals(FilmViewMode.NEGATIVE, parsed.viewMode)
        assertEquals(1.45f, parsed.grainScale, 1e-5f)
        assertEquals(1.80f, parsed.halationScale, 1e-5f)
        assertTrue(parsed.scannerAuto)
        assertEquals(FilmLensCharacter.SLR_35MM, parsed.lensCharacter)
        assertEquals(-0.75f, parsed.exposureEv, 1e-5f)
    }

    @Test
    fun `fromFloatArray handles null, short, and out-of-range inputs safely`() {
        val def = FilmRecipe.fromFloatArray(null)
        assertEquals(FilmStock.KODAK_PORTRA_400, def.stock)
        assertEquals(FilmPaper.KODAK_PORTRA_ENDURA, def.paper)
        assertEquals(FilmViewMode.POSITIVE, def.viewMode)
        assertEquals(FilmLensCharacter.CLEAN, def.lensCharacter)
        assertFalse(def.scannerAuto)

        val clamped = FilmRecipe.fromFloatArray(
            floatArrayOf(99f, -5f, 9f, 5.0f, -1.0f, 0.2f, 99f, 10.0f)
        )
        assertEquals(FilmStock.KODAK_PORTRA_400, clamped.stock)
        assertEquals(FilmPaper.KODAK_PORTRA_ENDURA, clamped.paper)
        assertEquals(FilmViewMode.POSITIVE, clamped.viewMode)
        assertEquals(2.0f, clamped.grainScale, 1e-5f)
        assertEquals(0.0f, clamped.halationScale, 1e-5f)
        assertFalse(clamped.scannerAuto)
        assertEquals(FilmLensCharacter.CLEAN, clamped.lensCharacter)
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
    fun `all stocks, papers, and lens characters map to valid label resources`() {
        FilmStock.entries.forEach { assertTrue(it.labelResId() != 0) }
        FilmPaper.entries.forEach { assertTrue(it.labelResId() != 0) }
        FilmLensCharacter.entries.forEach { assertTrue(it.labelResId() != 0) }
    }

    @Test
    fun `DarkbagPreferences toFilmRecipe preserves defaults and bounds`() {
        val prefs = top.maary.darkbag.repository.DarkbagPreferences(
            filmModeEnabled = true,
            filmStockIndex = FilmStock.KODAK_GOLD_200.index,
            filmPaperIndex = FilmPaper.FUJI_CRYSTAL_ARCHIVE.index,
            filmGrainScale = 1.3f,
            filmHalationScale = 0.6f,
            filmScannerAuto = true,
            filmLensCharacter = FilmLensCharacter.COMPACT_35MM.index
        )
        val fr = prefs.toFilmRecipe()
        assertEquals(FilmStock.KODAK_GOLD_200, fr.stock)
        assertEquals(FilmPaper.FUJI_CRYSTAL_ARCHIVE, fr.paper)
        assertEquals(1.3f, fr.grainScale, 1e-5f)
        assertEquals(0.6f, fr.halationScale, 1e-5f)
        assertTrue(fr.scannerAuto)
        assertEquals(FilmLensCharacter.COMPACT_35MM, fr.lensCharacter)
        assertEquals(2, prefs.colorEngineMode)
    }
}
