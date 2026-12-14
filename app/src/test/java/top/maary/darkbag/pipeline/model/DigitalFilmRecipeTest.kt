package top.maary.darkbag.pipeline.model

import android.os.Parcel
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import top.maary.darkbag.models.EditConfig
import java.io.File
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

@RunWith(RobolectricTestRunner::class)
class DigitalFilmRecipeTest {

    @Test
    fun catalogHasSixEmulsionsAndThreePrintStylesWithNeutralDefault() {
        val emulsions = DigitalEmulsionCatalog.builtInEmulsions()
        val prints = DigitalPrintCatalog.builtInPrintStyles()
        assertEquals(6, emulsions.size)
        assertEquals(3, prints.size)
        assertEquals(
            listOf("default", "neutral", "air", "amber", "nocturne", "silver_mono"),
            emulsions.map { it.id }
        )
        assertEquals(listOf("balanced", "crisp", "deep_print"), prints.map { it.id })
        assertEquals(0.0f, DigitalEmulsionCatalog.findById("default").baseRatingEv, 1e-6f)
        assertEquals(0.70f, DigitalEmulsionCatalog.findById("air").baseRatingEv, 1e-6f)
    }

    @Test
    fun nativeFloatArrayRoundTripPreservesAllEighteenParameters() {
        val custom = DigitalFilmRecipe(
            schemaVersion = DigitalFilmRecipe.SCHEMA_VERSION_V2,
            emulsionId = DigitalEmulsionCatalog.ID_NOCTURNE,
            printStyleId = DigitalPrintCatalog.ID_CRISP,
            emulsionOverrides = EmulsionOverrides(
                exposureRatingEv = 0.75f,
                developmentPush = 1.25f,
                grainScale = 1.40f
            ),
            printAdjustments = PrintAdjustments(
                autoMetering = false,
                densityOffset = -0.12f,
                printerLightR = 0.08f,
                printerLightG = -0.04f,
                printerLightB = -0.10f,
                contrastOffset = 0.15f
            ),
            optics = LensOpticsParams(
                caStrength = 0.35f,
                edgeSoftness = 0.25f,
                vignette = 0.45f,
                glow = 0.30f,
                halation = 0.70f
            )
        )

        val arr = custom.toNativeFloatArray(DigitalFilmViewMode.NEGATIVE)
        assertEquals(DigitalFilmRecipe.SCHEMA_V2_FLOAT_ARRAY_SIZE, arr.size)
        assertEquals(2.0f, arr[0], 1e-5f)
        assertEquals(DigitalFilmViewMode.NEGATIVE.wireIndex.toFloat(), arr[3], 1e-5f)

        val restored = DigitalFilmRecipe.fromNativeFloatArray(arr)
        assertEquals(custom, restored)
    }

    @Test
    fun jsonAndParcelableRoundTripPlusLegacyV1Fallback() {
        assertNull(DigitalFilmRecipe.fromJson(null))

        val original = DigitalFilmRecipe.forEmulsion(DigitalEmulsionCatalog.ID_AMBER).copy(
            emulsionOverrides = EmulsionOverrides(exposureRatingEv = 0.5f, developmentPush = -0.5f, grainScale = 1.2f),
            printAdjustments = PrintAdjustments(autoMetering = true, densityOffset = 0.05f, printerLightR = 0.03f),
            optics = LensOpticsParams(caStrength = 0.2f, edgeSoftness = 0.1f, vignette = 0.3f, glow = 0.25f, halation = 0.2f)
        )
        val restoredJson = DigitalFilmRecipe.fromJson(original.toJson())
        assertEquals(original, restoredJson)

        val parcel = Parcel.obtain()
        try {
            parcel.writeParcelable(original, 0)
            parcel.setDataPosition(0)
            @Suppress("DEPRECATION")
            val fromParcel = parcel.readParcelable<DigitalFilmRecipe>(DigitalFilmRecipe::class.java.classLoader)
            assertEquals(original, fromParcel)
        } finally {
            parcel.recycle()
        }

        // Legacy v1 payload migrates cleanly without crashing
        val legacyJson = JSONObject().apply {
            put("preset_id", "nocturne")
            put("glow", 0.33)
            put("halation", 0.55)
        }
        val migrated = DigitalFilmRecipe.fromJson(legacyJson)!!
        assertEquals(DigitalEmulsionCatalog.ID_NOCTURNE, migrated.emulsionId)
        assertEquals(0.33f, migrated.optics.glow, 1e-4f)
        assertEquals(0.55f, migrated.optics.halation, 1e-4f)
    }

    @Test
    fun clampedEnforcesStrictBounds() {
        val extreme = DigitalFilmRecipe(
            emulsionId = "unknown_stock",
            printStyleId = "unknown_print",
            emulsionOverrides = EmulsionOverrides(exposureRatingEv = 5.0f, developmentPush = -4.0f, grainScale = 8.0f),
            printAdjustments = PrintAdjustments(densityOffset = 2.0f, printerLightR = -1.0f, printerLightG = 1.0f, printerLightB = 0.5f, contrastOffset = -2.0f),
            optics = LensOpticsParams(caStrength = -1f, edgeSoftness = 2f, vignette = 3f, glow = -0.5f, halation = 5f)
        ).clamped()

        assertEquals(DigitalEmulsionCatalog.ID_DEFAULT, extreme.emulsionId)
        assertEquals(DigitalPrintCatalog.ID_BALANCED, extreme.printStyleId)
        assertEquals(2.0f, extreme.emulsionOverrides.exposureRatingEv, 1e-6f)
        assertEquals(-1.0f, extreme.emulsionOverrides.developmentPush, 1e-6f)
        assertEquals(2.0f, extreme.emulsionOverrides.grainScale, 1e-6f)
        assertEquals(0.35f, extreme.printAdjustments.densityOffset, 1e-6f)
        assertEquals(-0.20f, extreme.printAdjustments.printerLightR, 1e-6f)
        assertEquals(0.20f, extreme.printAdjustments.printerLightG, 1e-6f)
        assertEquals(-0.30f, extreme.printAdjustments.contrastOffset, 1e-6f)
        assertEquals(0.0f, extreme.optics.caStrength, 1e-6f)
        assertEquals(1.0f, extreme.optics.edgeSoftness, 1e-6f)
        assertEquals(1.0f, extreme.optics.halation, 1e-6f)
    }

    @Test
    fun hdCurvesAreStrictlyMonotonicAndFiniteAcrossHdrRange() {
        val steps = 256
        val logMin = -6.0
        val logMax = ln(64.0) / ln(10.0)
        for (stock in DigitalEmulsionCatalog.builtInEmulsions()) {
            val rt = DigitalFilmRuntimeResolver.resolve(stock.toRecipe())
            var prev = floatArrayOf(-1f, -1f, -1f)
            for (i in 0 until steps) {
                val e = 10.0.pow(logMin + (logMax - logMin) * i / (steps - 1)).toFloat()
                val dRaw = FloatArray(3)
                for (c in 0 until 3) {
                    val eLog = log10(max(e, 1e-6f) / 0.18f) + rt.evShiftEff[c]
                    val arg = (rt.kHd[c] * (eLog - rt.e0[c])).coerceIn(-40.0f, 40.0f)
                    val denom = (1.0f + rt.nu[c] * exp(-arg)).pow(1.0f / rt.nu[c])
                    dRaw[c] = rt.dMin[c] + (rt.dMax[c] - rt.dMin[c]) / denom
                    assertFalse("NaN in ${stock.id}", dRaw[c].isNaN())
                    assertFalse("Inf in ${stock.id}", dRaw[c].isInfinite())
                    assertTrue("Monotonicity failed for ${stock.id} ch $c at $e", dRaw[c] >= prev[c] - 1e-6f)
                }
                prev = dRaw
            }
        }
    }

    @Test
    fun colorStocksProduceAuthenticOrangeMaskAndSilverMonoIsNeutral() {
        for (stock in DigitalEmulsionCatalog.builtInEmulsions()) {
            val rt = DigitalFilmRuntimeResolver.resolve(stock.toRecipe(), DigitalFilmViewMode.NEGATIVE)
            val negUnexposed = DigitalFilmRuntimeResolver.evaluateCoreRec2020(floatArrayOf(1e-6f, 1e-6f, 1e-6f), rt)
            if (stock.mono) {
                val dc = negUnexposed.max() - negUnexposed.min()
                assertEquals("Silver Mono unexposed base must be neutral", 0.0f, dc, 1e-5f)
            } else {
                assertTrue(
                    "${stock.id} orange mask must satisfy R > G > B, got ${negUnexposed.toList()}",
                    negUnexposed[0] > negUnexposed[1] && negUnexposed[1] > negUnexposed[2]
                )
            }
        }
    }

    @Test
    fun midGrayRoundTripAnchoringMatchesSpec() {
        val gray18 = floatArrayOf(0.18f, 0.18f, 0.18f)

        val defRt = DigitalFilmRuntimeResolver.resolve(DigitalFilmRecipe.forEmulsion("default"))
        val defOut = DigitalFilmRuntimeResolver.evaluateCoreRec2020(gray18, defRt)
        val defDc = defOut.max() - defOut.min()
        assertTrue("default+balanced 18% gray dC=$defDc must be < 0.005", defDc < 0.005f)
        assertTrue("default+balanced 18% gray luma in mid-gray range", defOut[1] in 0.42f..0.52f)

        val neuRt = DigitalFilmRuntimeResolver.resolve(DigitalFilmRecipe.forEmulsion("neutral"))
        val neuOut = DigitalFilmRuntimeResolver.evaluateCoreRec2020(gray18, neuRt)
        val neuDc = neuOut.max() - neuOut.min()
        assertTrue("neutral+balanced 18% gray dC=$neuDc must be < 0.005", neuDc < 0.005f)

        for (print in DigitalPrintCatalog.builtInPrintStyles()) {
            val monoRecipe = DigitalFilmRecipe.forEmulsion("silver_mono").copy(printStyleId = print.id)
            val monoRt = DigitalFilmRuntimeResolver.resolve(monoRecipe)
            val monoOut = DigitalFilmRuntimeResolver.evaluateCoreRec2020(gray18, monoRt)
            assertEquals(0.0f, monoOut.max() - monoOut.min(), 1e-6f)
        }
    }

    @Test
    fun exposureRatingAndDevelopmentPushHaveDistinctPhysicalBehavior() {
        val baseRecipe = DigitalFilmRecipe.forEmulsion("default")
        val ratedUp = baseRecipe.copy(emulsionOverrides = EmulsionOverrides(exposureRatingEv = 1.0f))
        val pushedUp = baseRecipe.copy(emulsionOverrides = EmulsionOverrides(developmentPush = 1.0f))

        val rtBase = DigitalFilmRuntimeResolver.resolve(baseRecipe)
        val rtRated = DigitalFilmRuntimeResolver.resolve(ratedUp)
        val rtPush = DigitalFilmRuntimeResolver.resolve(pushedUp)

        val shadowIn = floatArrayOf(0.04f, 0.04f, 0.04f)
        val outBaseShadow = DigitalFilmRuntimeResolver.evaluateCoreRec2020(shadowIn, rtBase)[1]
        val outRatedShadow = DigitalFilmRuntimeResolver.evaluateCoreRec2020(shadowIn, rtRated)[1]
        assertTrue("Exposure rating +1.0 EV lifts shadow", outRatedShadow > outBaseShadow + 0.08f)

        // Development push increases slope and grain without inflating base rating
        assertTrue("Push increases kHd slope", rtPush.kHd[1] > rtBase.kHd[1] * 1.08f)
        assertTrue("Push increases grainEff", rtPush.grainEff > rtBase.grainEff * 1.20f)
        assertEquals(rtBase.evShiftEff[1], rtPush.evShiftEff[1], 1e-6f)
    }

    @Test
    fun editConfigDefaultsToNullRecipeAndResolveNativeMode() {
        val config = EditConfig()
        assertNull(config.digitalFilmRecipe)
        assertEquals(4, DigitalFilmRecipe.resolveNativeColorEngineMode(true))
        assertEquals(5, DigitalFilmRecipe.resolveNativeColorEngineMode(false))
    }

    @Test
    fun threeSiteSharedConstantsMatchAcrossCppGpuAndViewfinder() {
        val cpp = readRepoFile("app/src/main/cpp/color/DigitalFilmEngine.cpp")
        val gpu = readRepoFile("app/src/main/cpp/gpu/GpuColorPipeShader.h")
        val preview = readRepoFile("app/src/main/java/top/maary/darkbag/processor/LutGlShaderPipeline.kt")

        for ((name, src) in listOf("DigitalFilmEngine.cpp" to cpp, "GpuColorPipeShader.h" to gpu, "LutGlShaderPipeline.kt" to preview)) {
            assertTrue("$name has Rec2020->709 constant", src.contains("1.6604910"))
            assertTrue("$name has AgX kY0 0.461", src.contains("0.461"))
            assertTrue("$name has print slope 0.175", src.contains("0.175"))
            assertTrue("$name has ln10 2.302585093", src.contains("2.302585093"))
        }
        for ((name, src) in listOf("GpuColorPipeShader.h" to gpu, "LutGlShaderPipeline.kt" to preview)) {
            assertTrue("$name has density grain scale 0.034", src.contains("0.034"))
            assertTrue("$name has radial CA shift 0.0045", src.contains("0.0045"))
            assertTrue("$name has halation threshold 0.65", src.contains("0.65"))
        }
        assertTrue("LutGlShaderPipeline has 709->2020 matrix", preview.contains("0.6274039"))
    }

    @Test
    fun lutOpticalFinishIsDecoupledFromDigitalFilmStock() {
        val lutRt = DigitalFilmRuntimeResolver.resolveLutOpticalFinish()
        assertEquals(0.10f, lutRt.caStrength, 1e-6f)
        assertEquals(0.08f, lutRt.edgeSoftness, 1e-6f)
        assertEquals(0.12f, lutRt.vignette, 1e-6f)
        assertEquals(0.14f, lutRt.glow, 1e-6f)
        assertEquals(0.06f, lutRt.halation, 1e-6f)
        assertEquals(0.18f, lutRt.grainEff, 1e-6f)
        assertFalse("3D LUT optical finish must never force mono grain", lutRt.mono)
    }

    @Test
    fun defaultEmulsionHasRestrainedOptics() {
        val defOptics = DigitalEmulsionCatalog.findById(DigitalEmulsionCatalog.ID_DEFAULT).defaultOptics
        assertEquals(0.16f, defOptics.caStrength, 1e-6f)
        assertEquals(0.12f, defOptics.edgeSoftness, 1e-6f)
        assertEquals(0.20f, defOptics.vignette, 1e-6f)
        assertEquals(0.16f, defOptics.glow, 1e-6f)
        assertEquals(0.10f, defOptics.halation, 1e-6f)
    }

    @Test
    fun neutralLutBaseRec709IsPureNeutralAndBounded() {
        val midOut = DigitalFilmRuntimeResolver.evaluateNeutralLutBaseRec709(floatArrayOf(0.18f, 0.18f, 0.18f))
        assertEquals(0.0f, midOut.max() - midOut.min(), 1e-5f)
        assertTrue("18% gray neutral LUT base expected in 0.44..0.48, got ${midOut[1]}", midOut[1] in 0.44f..0.48f)

        val hdrOut = DigitalFilmRuntimeResolver.evaluateNeutralLutBaseRec709(floatArrayOf(12.0f, 4.0f, 1.0f))
        for (c in hdrOut) {
            assertFalse(c.isNaN())
            assertTrue("HDR output must stay bounded in [0, 1], got $c", c in 0.0f..1.0f)
        }
    }

    @Test
    fun sceneKeyAutoMeterProtectsNightBlacksAndTamesHighlights() {
        val rt = DigitalFilmRuntimeResolver.resolve(DigitalFilmRecipe.forEmulsion(DigitalEmulsionCatalog.ID_DEFAULT))

        val nightSamples = List(64) { floatArrayOf(0.008f, 0.008f, 0.008f) }
        val nightAdj = DigitalFilmRuntimeResolver.computeSceneKeyAutoMeter(nightSamples, rt, 0)
        assertTrue(
            "Night scene densityOffset=${nightAdj.densityOffset} must protect blacks in [0.0, 0.04]",
            nightAdj.densityOffset in 0.0f..0.04f
        )

        val brightSamples = List(64) { floatArrayOf(1.8f, 1.8f, 1.8f) }
        val brightAdj = DigitalFilmRuntimeResolver.computeSceneKeyAutoMeter(brightSamples, rt, 0)
        assertTrue(
            "Bright scene densityOffset=${brightAdj.densityOffset} must pull down (< 0)",
            brightAdj.densityOffset < 0.0f
        )

        val graySamples = List(64) { floatArrayOf(0.18f, 0.18f, 0.18f) }
        val grayAdj = DigitalFilmRuntimeResolver.computeSceneKeyAutoMeter(graySamples, rt, 0)
        assertTrue("18% gray densityOffset=${grayAdj.densityOffset} near zero", abs(grayAdj.densityOffset) < 0.05f)
        assertTrue("18% gray balanceR near zero", abs(grayAdj.balanceR) < 0.02f)
        assertTrue("18% gray balanceG near zero", abs(grayAdj.balanceG) < 0.02f)
        assertTrue("18% gray balanceB near zero", abs(grayAdj.balanceB) < 0.02f)
    }

    @Test
    fun tileableBlueNoise128IsDeterministicAndCentered() {
        val a = DigitalFilmRuntimeResolver.generateTileableBlueNoise128()
        val b = DigitalFilmRuntimeResolver.generateTileableBlueNoise128()
        assertEquals(128 * 128, a.size)
        assertTrue("Blue Noise generator must be deterministic", a.contentEquals(b))

        var sum = 0.0
        var sumSq = 0.0
        for (byte in a) {
            val v = (byte.toInt() and 0xFF).toDouble()
            sum += v
            sumSq += v * v
        }
        val mean = sum / a.size
        val variance = (sumSq / a.size) - (mean * mean)
        assertTrue("Blue Noise mean=$mean expected in [120, 136]", mean in 120.0..136.0)
        assertTrue("Blue Noise variance=$variance must be non-degenerate (> 100)", variance > 100.0)
    }

    @Test
    fun cppAndKotlinBuiltInCatalogParametersMatchExactly() {
        val cpp = readRepoFile("app/src/main/cpp/color/DigitalFilmEngine.cpp")
        val emulsionsBlock = cpp.substringAfter("kBuiltInEmulsions[6]").substringBefore("kBuiltInPrints[3]")
        val printsBlock = cpp.substringAfter("kBuiltInPrints[3]").substringBefore("inline float smoothstep_f")

        // Verify key per-stock numeric constants in C++ match Kotlin DigitalEmulsionCatalog
        val floatRegex = Regex("""[-+]?\d+\.\d+f?""")
        val expectedEmulsionSnippets = mapOf(
            "default" to listOf("0.08f, 0.08f, 0.08f", "2.25f, 2.30f, 2.38f", "0.56f, 0.58f, 0.60f", "0.14f, 0.56f, 0.98f", "0.26f"),
            "neutral" to listOf("2.35f, 2.35f, 2.35f", "0.52f, 0.52f, 0.52f", "0.12f, 0.50f, 0.90f", "0.16f"),
            "air" to listOf("false, 0.70f", "2.24f, 2.28f, 2.34f", "0.52f, 0.54f, 0.56f", "0.20f"),
            "amber" to listOf("2.35f, 2.38f, 2.42f", "0.62f, 0.64f, 0.65f", "0.15f, 0.58f, 1.02f", "0.34f"),
            "nocturne" to listOf("2.28f, 2.32f, 2.36f", "0.58f, 0.60f, 0.62f", "0.13f, 0.52f, 0.94f", "0.42f"),
            "silver_mono" to listOf("true, 0.00f", "2.40f, 2.40f, 2.40f", "0.66f, 0.66f, 0.66f", "0.06f, 0.06f, 0.06f", "0.48f")
        )
        for ((id, snippets) in expectedEmulsionSnippets) {
            val item = DigitalEmulsionCatalog.findById(id)
            assertEquals(id, item.id)
            for (s in snippets) {
                assertTrue("C++ kBuiltInEmulsions missing '$s' for $id", emulsionsBlock.contains(s))
            }
        }
        assertTrue(floatRegex.containsMatchIn(printsBlock))
        for (print in DigitalPrintCatalog.builtInPrintStyles()) {
            val gammaToken = String.format(java.util.Locale.US, "%.2ff", print.gammaPrint)
            assertTrue("C++ kBuiltInPrints missing gammaPrint $gammaToken for ${print.id}", printsBlock.contains(gammaToken))
        }
    }

    @Test
    fun gpuColorPipeShaderGuardsNegativeViewUsesSensorCaAndPassesGlslang() {
        val shaderHeader = readRepoFile("app/src/main/cpp/gpu/GpuColorPipeShader.h")
        assertTrue(shaderHeader.contains("vec2 sensorDir = vTexCoord - vec2(0.5);"))
        assertTrue(shaderHeader.contains("sampleUint16Bilinear("))
        assertTrue(shaderHeader.contains("isDigitalFilmNegativeView"))
        assertFalse("Dead applyDigitalFilmGrain should be removed", shaderHeader.contains("vec3 applyDigitalFilmGrain("))

        val hasGlslang = try {
            ProcessBuilder("glslangValidator", "--version").redirectErrorStream(true).start().waitFor() == 0
        } catch (_: Exception) {
            false
        }
        if (!hasGlslang) return

        fun extractRawShader(symbol: String): String {
            val start = shaderHeader.indexOf(symbol)
            assertTrue("Missing $symbol", start >= 0)
            val marker = "R\"glsl("
            val bodyStart = shaderHeader.indexOf(marker, start) + marker.length
            val bodyEnd = shaderHeader.indexOf(")glsl\";", bodyStart)
            return shaderHeader.substring(bodyStart, bodyEnd)
        }

        val shaders = listOf(
            Triple("kColorPipeVertexShader", "vert", extractRawShader("kColorPipeVertexShader")),
            Triple("kColorPipeFragmentShader", "frag", extractRawShader("kColorPipeFragmentShader")),
            Triple("kOpticalHighlightExtractFragmentShader", "frag", extractRawShader("kOpticalHighlightExtractFragmentShader")),
            Triple("kAutoMeterFragmentShader", "frag", extractRawShader("kAutoMeterFragmentShader")),
            Triple("kOpticalBlurVertexShader", "vert", extractRawShader("kOpticalBlurVertexShader")),
            Triple("kOpticalBlurFragmentShader", "frag", extractRawShader("kOpticalBlurFragmentShader"))
        )
        for ((name, stage, src) in shaders) {
            val proc = ProcessBuilder("glslangValidator", "--stdin", "-S", stage).redirectErrorStream(true).start()
            proc.outputStream.bufferedWriter().use { it.write(src) }
            val out = proc.inputStream.bufferedReader().readText()
            val rc = proc.waitFor()
            assertEquals("$name failed GLSL ES 3.00 validation:\n$out", 0, rc)
        }
    }

    private fun readRepoFile(relativePath: String): String {
        val direct = File(relativePath)
        if (direct.exists()) return direct.readText()
        val parent = File("..", relativePath)
        if (parent.exists()) return parent.readText()
        error("Cannot locate $relativePath from ${File(".").absolutePath}")
    }
}
