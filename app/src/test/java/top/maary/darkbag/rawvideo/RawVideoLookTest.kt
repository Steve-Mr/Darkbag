package top.maary.darkbag.rawvideo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import top.maary.darkbag.models.ColorLook
import top.maary.darkbag.models.EditConfig
import top.maary.darkbag.models.FilmRecipe
import top.maary.darkbag.models.FilmStock
import top.maary.darkbag.models.FilmViewMode
import top.maary.darkbag.models.toColorLook
import top.maary.darkbag.models.withColorLook

class RawVideoLookTest {
    private fun baseHeader(
        activeLogName: String = "",
        activeLutName: String = ""
    ) = RawVideoNative.Header(
        width = 16,
        height = 12,
        bitDepth = 10,
        cfaPattern = 0,
        fps = 24f,
        compressionType = 0,
        audioSampleRate = 48000,
        audioChannels = 1,
        whiteLevel = 1023,
        blackLevel = floatArrayOf(64f, 64f, 64f, 64f),
        neutralPoint = floatArrayOf(0.5f, 1.0f, 0.7f),
        activeLutName = activeLutName,
        activeLogName = activeLogName,
        frameCount = 10
    )

    private fun roundTrip(config: EditConfig): EditConfig {
        val (log, lut) = config.toColorLook().toRawVideoHeader()
        val g = config.toRawVideoHeaderGrading()
        val hdr = baseHeader(activeLogName = log, activeLutName = lut).copy(
            gradingFlags = g[0].toInt(),
            colorEngineMode = g[1].toInt(),
            filmStock = g[2].toInt(),
            filmViewMode = g[3].toInt(),
            filmExposureEv = g[4],
            filmGrainScale = g[5],
            filmHalationScale = g[6],
            exposure = g[7],
            contrast = g[8],
            saturation = g[9],
            highlights = g[10],
            shadows = g[11],
            whites = g[12],
            blacks = g[13],
            wbMode = g[14].toInt(),
            wbTempOffset = g[15],
            wbTintOffset = g[16],
            wbManualTempK = g[17]
        )
        return hdr.toRawVideoEditConfig()
    }

    @Test
    fun replacingLegacyLutWithEverydayClearsBothHeaderSlots() {
        val previous = ColorLook.LogLut("F-Log2", "old.cube").toRawVideoHeader()
        assertEquals(ColorLook.LogLut("F-Log2", "old.cube"), rawVideoLook(previous.first, previous.second))
        val (log, lut) = ColorLook.Everyday.toRawVideoHeader()
        assertEquals("builtin:5", log)
        assertEquals("", lut)
        assertEquals(ColorLook.Everyday, rawVideoLook(log, lut))
        assertEquals(ColorLook.Standard(0), rawVideoLook("", ""))
    }

    @Test
    fun v3HeaderRoundTripsAllModernFilmStocksStandardEnginesEverydayAndLogLut() {
        for (stock in FilmStock.entries) {
            for (viewMode in FilmViewMode.entries) {
                val cfg = EditConfig(exposure = 0.5f, contrast = 0.1f, saturation = -0.2f).withColorLook(
                    ColorLook.ModernFilm(
                        FilmRecipe(
                            stock = stock,
                            viewMode = viewMode,
                            grainScale = 0.7f,
                            halationScale = 1.4f,
                            exposureEv = -0.5f
                        )
                    )
                )
                val decoded = roundTrip(cfg)
                val look = decoded.toColorLook() as ColorLook.ModernFilm
                assertEquals(stock, look.recipe.stock)
                assertEquals(viewMode, look.recipe.viewMode)
                assertEquals(0.7f, look.recipe.grainScale, 1e-4f)
                assertEquals(1.4f, look.recipe.halationScale, 1e-4f)
                assertEquals(-0.5f, look.recipe.exposureEv, 1e-4f)
                assertEquals(0.5f, decoded.exposure, 1e-4f)
                assertEquals(0.1f, decoded.contrast, 1e-4f)
                assertEquals(-0.2f, decoded.saturation, 1e-4f)
            }
        }

        for (engine in 0..3) {
            val decoded = roundTrip(EditConfig().withColorLook(ColorLook.Standard(engine)))
            assertEquals(ColorLook.Standard(engine), decoded.toColorLook())
            assertNull(decoded.filmRecipe)
        }

        val everydayDecoded = roundTrip(EditConfig().withColorLook(ColorLook.Everyday))
        assertEquals(ColorLook.Everyday, everydayDecoded.toColorLook())

        val logLutDecoded = roundTrip(EditConfig().withColorLook(ColorLook.LogLut("S-Log3", "cine.cube")))
        assertEquals(ColorLook.LogLut("S-Log3", "cine.cube"), logLutDecoded.toColorLook())
    }

    @Test
    fun legacyHeaderWithoutExtendedFlagsPreservesV1V2Behavior() {
        val empty = baseHeader().toRawVideoEditConfig()
        assertEquals(ColorLook.Standard(0), empty.toColorLook())
        assertEquals(0, empty.colorEngineMode)
        assertNull(empty.filmRecipe)

        val everyday = baseHeader(activeLogName = "builtin:5").toRawVideoEditConfig()
        assertEquals(ColorLook.Everyday, everyday.toColorLook())

        val logOnly = baseHeader(activeLogName = "F-Log2").toRawVideoEditConfig()
        assertEquals(ColorLook.LogLut("F-Log2", null), logOnly.toColorLook())
        assertNotNull(logOnly)
    }

    @Test
    fun v3HeaderRoundTripsHswbAndWhiteBalanceSettings() {
        val cfg = EditConfig(
            exposure = 0.25f,
            contrast = 0.15f,
            saturation = -0.1f,
            highlights = -0.4f,
            shadows = 0.6f,
            whites = 0.2f,
            blacks = -0.3f,
            wbMode = 2,
            wbTempOffset = 18.5f,
            wbTintOffset = -7.25f,
            wbManualTempK = 6400f
        ).withColorLook(ColorLook.Everyday)

        val decoded = roundTrip(cfg)
        assertEquals(-0.4f, decoded.highlights, 1e-4f)
        assertEquals(0.6f, decoded.shadows, 1e-4f)
        assertEquals(0.2f, decoded.whites, 1e-4f)
        assertEquals(-0.3f, decoded.blacks, 1e-4f)
        assertEquals(2, decoded.wbMode)
        assertEquals(18.5f, decoded.wbTempOffset, 1e-4f)
        assertEquals(-7.25f, decoded.wbTintOffset, 1e-4f)
        assertEquals(6400f, decoded.wbManualTempK, 1e-4f)
    }
}
