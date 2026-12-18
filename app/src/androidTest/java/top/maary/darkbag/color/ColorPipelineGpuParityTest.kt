package top.maary.darkbag.color

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import top.maary.darkbag.models.CaptureMetadata
import top.maary.darkbag.models.FilmRecipe
import top.maary.darkbag.models.FilmStock
import top.maary.darkbag.models.FilmViewMode
import top.maary.darkbag.processor.ColorProcessor
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Layer 2 On-Device CPU vs GPU Color Pipeline Parity Test.
 *
 * Synthesizes a deterministic 512x512 16-bit Bayer RGGB calibration DNG in memory
 * (gray wedge, 24 ColorChecker patches, 256x256 uniform 18% gray region, and a 95% linear
 * halation hotspot) and runs it through both `useGpu = false` (CPU reference) and
 * `useGpu = true` (device GLES 3.0 GPU pipeline).
 * Linear DNG and TIFF are CPU-only controls, never GPU parity samples.
 *
 * Artifacts (CPU PNG, GPU PNG, 10x Diff Heatmap PNG, parity_report_*.json) are saved to
 * `/sdcard/Android/data/top.maary.darkbag/files/color_lab_parity/` for `adb pull`.
 */
@RunWith(AndroidJUnit4::class)
class ColorPipelineGpuParityTest {

    companion object {
        private const val W = 512
        private const val H = 512
        private const val WHITE_LEVEL = 16383
        private const val MID_GRAY_LINEAR = 0.18f

        // Standard D65 sRGB -> XYZ -> Rec.709 identity CCM for synthetic sensor
        private val IDENTITY_CCM = floatArrayOf(
            1f, 0f, 0f,
            0f, 1f, 0f,
            0f, 0f, 1f
        )

        private val COLORCHECKER_SRGB = arrayOf(
            intArrayOf(115, 82, 68), intArrayOf(194, 150, 130), intArrayOf(98, 122, 157),
            intArrayOf(87, 108, 67), intArrayOf(133, 128, 177), intArrayOf(103, 189, 170),
            intArrayOf(214, 126, 44), intArrayOf(80, 91, 166), intArrayOf(193, 90, 99),
            intArrayOf(94, 60, 108), intArrayOf(157, 188, 64), intArrayOf(224, 163, 46),
            intArrayOf(56, 61, 150), intArrayOf(70, 148, 73), intArrayOf(175, 54, 60),
            intArrayOf(231, 199, 31), intArrayOf(187, 86, 149), intArrayOf(8, 133, 161),
            intArrayOf(243, 243, 242), intArrayOf(200, 200, 200), intArrayOf(160, 160, 160),
            intArrayOf(122, 122, 121), intArrayOf(85, 85, 85), intArrayOf(52, 52, 52)
        )
    }

    private lateinit var context: Context
    private val dngBytes by lazy { buildSyntheticCalibrationDng() }
    private lateinit var artifactDir: File
    private val reportEntries = JSONArray()

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue("Failed to load darkbag_film_pack.bin", ColorProcessor.ensureFilmPackLoaded(context))
        artifactDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "color_lab_parity").apply {
            mkdirs()
        }
    }

    @Test
    fun filmStocks_grainOff_gpuMatchesCpu() {
        for (stock in FilmStock.entries) {
            val recipe = FilmRecipe(stock = stock, grainScale = 0.0f, halationScale = 1.0f)
            val cpuBmp = render(useGpu = false, colorEngineMode = ColorProcessor.COLOR_ENGINE_C41_FILM, filmParams = recipe.toFloatArray())
            val gpuBmp = render(useGpu = true, colorEngineMode = ColorProcessor.COLOR_ENGINE_C41_FILM, filmParams = recipe.toFloatArray())
            val metrics = compareBitmaps(cpuBmp, gpuBmp)
            saveArtifacts("film_${stock.id}_grain_off", cpuBmp, gpuBmp, metrics)
            cpuBmp.recycle()
            gpuBmp.recycle()

            assertTrue(
                "Film ${stock.id} GPU/CPU PSNR too low: ${metrics.psnrDb} dB (meanDiff=${metrics.meanAbsDiff255})",
                metrics.psnrDb >= 34.0
            )
            assertTrue(
                "Film ${stock.id} meanAbsDiff255=${metrics.meanAbsDiff255} > 4.0",
                metrics.meanAbsDiff255 <= 4.0
            )
        }
        writeSummaryReport("film_grain_off")
    }

    @Test
    fun filmStocks_grainOn_gpuHasNoPeriodicGridOrColorCast() {
        for (stock in FilmStock.entries) {
            val recipeOff = FilmRecipe(stock = stock, grainScale = 0.0f, halationScale = 0.0f)
            val recipeOn = FilmRecipe(stock = stock, grainScale = 1.0f, halationScale = 0.0f)

            val gpuOff = render(useGpu = true, colorEngineMode = ColorProcessor.COLOR_ENGINE_C41_FILM, filmParams = recipeOff.toFloatArray())
            val gpuOn = render(useGpu = true, colorEngineMode = ColorProcessor.COLOR_ENGINE_C41_FILM, filmParams = recipeOn.toFloatArray())

            assertTrue("Grain had no effect on ${stock.id}", !gpuOff.sameAs(gpuOn))
            // Flat 18% gray region occupies [x: 24..232, y: 276..484]
            val stats = analyzeFlatGrayGrain(gpuOff, gpuOn, x0 = 24, y0 = 276, x1 = 232, y1 = 484)
            saveSinglePng("film_${stock.id}_gpu_grain_on.png", gpuOn)
            gpuOff.recycle()
            gpuOn.recycle()

            assertTrue(
                "GPU grain mean drift too large on ${stock.id}: ${stats.meanDrift255}",
                stats.meanDrift255 <= 1.8
            )
            assertTrue(
                "GPU grain RGB cast drift too large on ${stock.id}: ${stats.rgbCastDrift255}",
                stats.rgbCastDrift255 <= 2.2
            )
            assertTrue(
                "GPU grain periodic grid detected on ${stock.id}: lineCorrRatio=${stats.lineCorrRatio}",
                stats.lineCorrRatio <= 0.30
            )
        }
    }

    @Test
    fun filmStocks_negativeView_gpuMatchesCpuAndHasOrangeMask() {
        for (stock in FilmStock.entries) {
            if (stock.isSlide) continue
            val recipe = FilmRecipe(
                stock = stock,
                viewMode = FilmViewMode.NEGATIVE,
                grainScale = 0.0f,
                halationScale = 0.0f
            )
            val cpuBmp = render(useGpu = false, colorEngineMode = ColorProcessor.COLOR_ENGINE_C41_FILM, filmParams = recipe.toFloatArray())
            val gpuBmp = render(useGpu = true, colorEngineMode = ColorProcessor.COLOR_ENGINE_C41_FILM, filmParams = recipe.toFloatArray())
            val metrics = compareBitmaps(cpuBmp, gpuBmp)
            saveArtifacts("film_${stock.id}_negative", cpuBmp, gpuBmp, metrics)

            // Verify C-41 orange mask (R > G > B) on unexposed dark region [x: 272..488, y: 276..340]
            if (!stock.isMono) {
                val (rMean, gMean, bMean) = sampleMeanRgb(gpuBmp, 272, 276, 488, 340)
                assertTrue(
                    "Negative orange mask broken on ${stock.id}: R=$rMean G=$gMean B=$bMean",
                    rMean > gMean && gMean > bMean
                )
            }
            cpuBmp.recycle()
            gpuBmp.recycle()

            assertTrue(
                "Negative ${stock.id} GPU/CPU PSNR too low: ${metrics.psnrDb} dB",
                metrics.psnrDb >= 33.0
            )
        }
        writeSummaryReport("film_negative")
    }

    @Test
    fun standardColorEngines_gpuMatchesCpu() {
        for (engine in 0..3) {
            val cpuBmp = render(useGpu = false, colorEngineMode = engine)
            val gpuBmp = render(useGpu = true, colorEngineMode = engine)
            val metrics = compareBitmaps(cpuBmp, gpuBmp)
            saveArtifacts("standard_engine_$engine", cpuBmp, gpuBmp, metrics)
            cpuBmp.recycle()
            gpuBmp.recycle()

            assertTrue(
                "Standard engine $engine GPU/CPU PSNR too low: ${metrics.psnrDb} dB",
                metrics.psnrDb >= 38.0
            )
        }
        writeSummaryReport("standard_engines")
    }

    @Test
    fun logCurves_gpuMatchesCpu() {
        val logTypes = listOf(3 to "F-Log2", 5 to "S-Log3", 7 to "V-Log")
        for ((logIdx, name) in logTypes) {
            val cpuBmp = render(useGpu = false, targetLog = logIdx, colorEngineMode = 2)
            val gpuBmp = render(useGpu = true, targetLog = logIdx, colorEngineMode = 2)
            val metrics = compareBitmaps(cpuBmp, gpuBmp)
            saveArtifacts("log_${name.lowercase()}", cpuBmp, gpuBmp, metrics)
            cpuBmp.recycle()
            gpuBmp.recycle()

            assertTrue(
                "Log $name GPU/CPU PSNR too low: ${metrics.psnrDb} dB",
                metrics.psnrDb >= 38.0
            )
        }
        writeSummaryReport("log_curves")
    }

    @Test
    fun linearDng_cpuFallbackPreservesFilmRecipe() {
        val linearDng = buildLinearCalibrationDng()
        fun renderMono(exposureEv: Float): Bitmap {
            val bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            val recipe = FilmRecipe(
                stock = FilmStock.MONO, exposureEv = exposureEv, grainScale = 0f, halationScale = 0f
            )
            val ret = ColorProcessor.processRaw(
                dngData = linearDng, targetLog = 0, lutPath = null, outputJpgPath = null,
                useGpu = true, orientation = 0, mirror = false, outputBitmap = bitmap,
                colorEngineMode = ColorProcessor.COLOR_ENGINE_C41_FILM, filmParams = recipe.toFloatArray()
            )
            assertEquals("Linear DNG should report LibRaw CPU fallback", 1, ret)
            return bitmap
        }

        // Change only the last packed float. A discarded or truncated recipe yields the same image.
        val darker = renderMono(-1f)
        val brighter = renderMono(1f)
        try {
            val darkGray = sampleMeanRgb(darker, 24, 276, 232, 484).second
            val brightGray = sampleMeanRgb(brighter, 24, 276, 232, 484).second
            assertTrue("Linear DNG lost film EV: -1=$darkGray, +1=$brightGray", brightGray > darkGray + 1.0)
            // Red ColorChecker patch; allow for per-channel output dither.
            val (r, g, b) = sampleMeanRgb(brighter, 184, 178, 240, 202)
            assertTrue("Linear DNG lost Mono stock: R=$r G=$g B=$b", max(abs(r - g), abs(b - g)) <= 2.0)
        } finally {
            darker.recycle()
            brighter.recycle()
        }
    }

    @Test
    fun bayerDng_tiffReportsCpuFallbackAndWriteFailure() {
        fun exportTiff(target: File) = ColorProcessor.processRaw(
            dngData = dngBytes, targetLog = 0, lutPath = null, outputJpgPath = null,
            outputTiffPath = target.absolutePath, useGpu = true, orientation = 0, mirror = false
        )

        val file = File.createTempFile("color_lab_", ".tiff", context.cacheDir)
        try {
            assertEquals("TIFF is CPU-only even when GPU is requested", 1, exportTiff(file))
            assertTrue("No TIFF was written", file.length() > 0)
            assertEquals("Writing TIFF to a directory must fail", -1, exportTiff(context.cacheDir))
        } finally {
            file.delete()
        }
    }

    @Test
    fun invalidDng_reportsFailureNotFallback() {
        val bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        try {
            for (useGpu in listOf(false, true)) {
                val ret = ColorProcessor.processRaw(
                    dngData = ByteArray(512), targetLog = 0, lutPath = null, outputJpgPath = null,
                    useGpu = useGpu, orientation = 0, mirror = false, outputBitmap = bitmap
                )
                assertEquals("Invalid DNG must fail (useGpu=$useGpu)", -1, ret)
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun everyday_matchesCpuAndRejectsInvalidBuiltinRecipes() {
        val params = top.maary.darkbag.models.ColorLook.Everyday.toNativeParams(context)
        val gpu = render(true, params.targetLogIndex, params.colorEngineMode, lutPath = params.lutPath)
        val cpu = render(false, params.targetLogIndex, params.colorEngineMode, lutPath = params.lutPath)
        val logOnly = render(false, params.targetLogIndex, params.colorEngineMode)
        try {
            val metrics = compareBitmaps(cpu, gpu)
            saveArtifacts("everyday_v1", cpu, gpu, metrics)
            writeSummaryReport("everyday_v1")
            assertTrue("Everyday parity: $metrics", metrics.psnrDb >= 34.0 && metrics.meanAbsDiff255 <= 4.0)
            assertTrue("Everyday degraded to bare Log", compareBitmaps(cpu, logOnly).meanAbsDiff255 > 3.0)
            for (useGpu in listOf(true, false)) {
                for ((log, path) in listOf(0 to params.lutPath, 3 to "builtin://missing")) {
                    assertEquals(-1, ColorProcessor.processRaw(
                        dngData = dngBytes, targetLog = log, lutPath = path, outputJpgPath = null,
                        useGpu = useGpu, orientation = 0, mirror = false, outputBitmap = cpu
                    ))
                }
            }
        } finally {
            gpu.recycle()
            cpu.recycle()
            logOnly.recycle()
        }
    }

    private fun render(
        useGpu: Boolean,
        targetLog: Int = 0,
        colorEngineMode: Int,
        filmParams: FloatArray? = null,
        lutPath: String? = null
    ): Bitmap {
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val ret = ColorProcessor.processRaw(
            dngData = dngBytes,
            targetLog = targetLog,
            lutPath = lutPath,
            outputJpgPath = null,
            useGpu = useGpu,
            orientation = 0,
            mirror = false,
            outputBitmap = bmp,
            downsampleFactor = 1,
            colorEngineMode = colorEngineMode,
            filmParams = filmParams
        )
        Log.i("ColorPipelineParity", "Bayer engine=$colorEngineMode log=$targetLog useGpu=$useGpu ret=$ret")
        if (useGpu) {
            assertEquals("Expected native GPU execution (ret == 0), got $ret", 0, ret)
        } else {
            assertEquals("Expected native CPU execution (ret == 1), got $ret", 1, ret)
        }
        val low = sampleMeanRgb(bmp, 8, 32, 24, 48).second
        val high = sampleMeanRgb(bmp, W - 24, 32, W - 8, 48).second
        assertTrue("Empty or constant gray wedge (useGpu=$useGpu)", abs(high - low) > 1.0)
        return bmp
    }

    private fun buildSyntheticBayerBuffer(): ByteBuffer {
        val rawShorts = ShortArray(W * H)
        for (y in 0 until H) {
            for (x in 0 until W) {
                val (linR, linG, linB) = sampleSyntheticLinearRgb(x, y)
                // RGGB Bayer CFA pattern
                val v = when {
                    (y and 1) == 0 && (x and 1) == 0 -> linR
                    (y and 1) == 1 && (x and 1) == 1 -> linB
                    else -> linG
                }
                val dn = (v.coerceIn(0f, 1f) * WHITE_LEVEL).toInt().coerceIn(0, WHITE_LEVEL)
                rawShorts[y * W + x] = dn.toShort()
            }
        }
        val buf = ByteBuffer.allocateDirect(W * H * 2).order(ByteOrder.LITTLE_ENDIAN)
        buf.asShortBuffer().put(rawShorts)
        return buf
    }

    private fun buildSyntheticCalibrationDng(): ByteArray {
        val dngFile = File(context.cacheDir, "color_lab_synthetic_512.dng")
        if (dngFile.exists()) dngFile.delete()
        val ok = ColorProcessor.nativeWriteRawImageDng(
            rawBuffer = buildSyntheticBayerBuffer(),
            bufferOffset = 0,
            width = W,
            height = H,
            rowStrideBytes = W * 2,
            pixelStrideBytes = 2,
            outputPath = dngFile.absolutePath,
            outFd = -1,
            orientationDegrees = 0,
            whiteLevel = WHITE_LEVEL,
            blackLevelPattern = floatArrayOf(0f, 0f, 0f, 0f),
            cfaPattern = 0,
            colorMatrix1 = IDENTITY_CCM,
            colorMatrix2 = IDENTITY_CCM,
            forwardMatrix1 = null,
            forwardMatrix2 = null,
            calibrationIlluminant1 = 21,
            calibrationIlluminant2 = 21,
            neutralColorPoint = floatArrayOf(1f, 1f, 1f),
            lensShadingMap = null,
            lensShadingRows = 0,
            lensShadingCols = 0,
            activeArea = intArrayOf(0, 0, H, W),
            noiseProfile = null,
            iso = 100,
            exposureTimeNanos = 10_000_000L,
            focalLength = 24f,
            focalLength35mm = 24,
            fNumber = 1.8f,
            dngCompressionMode = 0,
            isHdrPlus = true
        )
        assertTrue("nativeWriteRawImageDng failed", ok && dngFile.exists())
        return dngFile.readBytes()
    }

    private fun buildLinearCalibrationDng(): ByteArray {
        val file = File.createTempFile("color_lab_linear_", ".dng", context.cacheDir)
        try {
            // The single-frame Halide route writes demosaiced RGB via the production write_dng.
            val ret = ColorProcessor.processHdrPlus(
                dngBuffer = buildSyntheticBayerBuffer(), numFrames = 1, width = W, height = H,
                orientation = 0, whiteLevel = WHITE_LEVEL, blackLevelPattern = IntArray(4),
                lensShadingMap = null, lensShadingRows = 0, lensShadingCols = 0,
                useSensorColorMatrix = false, whiteBalance = FloatArray(4) { 1f },
                ccm = IDENTITY_CCM, ccmAlt = null, exportMatrixAB = false, cfaPattern = 0,
                targetLog = 0, lutPath = null, outputJpgPath = null, outputDngPath = file.absolutePath,
                digitalGain = 1f, debugStats = null, zoomFactor = 1f, mirror = false,
                metadata = CaptureMetadata(iso = 100, make = "Darkbag", model = "Calibration"),
                colorMatrix1 = IDENTITY_CCM, colorMatrix2 = IDENTITY_CCM,
                neutralColorPoint = floatArrayOf(1f, 1f, 1f), dngCompressionMode = 0
            )
            assertEquals("Failed to generate Linear DNG", 0, ret)
            val bytes = file.readBytes()
            // Check the writer's main TIFF IFD, not an embedded JPEG preview or a filename.
            assertTrue("Missing Linear DNG header", bytes.size >= 8)
            val tiff = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals("Expected little-endian TIFF", 0x002a4949, tiff.getInt(0))
            val ifd = tiff.getInt(4)
            assertTrue("Invalid IFD0 offset", ifd in 8..(bytes.size - 2))
            val count = tiff.getShort(ifd).toInt() and 0xffff
            assertTrue("Truncated IFD0", count <= (bytes.size - ifd - 2) / 12)
            assertTrue("Expected LinearRaw PhotometricInterpretation in IFD0", (0 until count).any { i ->
                val entry = ifd + 2 + i * 12
                tiff.getShort(entry).toInt() == 0x0106 && (tiff.getShort(entry + 8).toInt() and 0xffff) == 34892
            })
            return bytes
        } finally {
            file.delete()
        }
    }

    private fun sampleSyntheticLinearRgb(x: Int, y: Int): Triple<Float, Float, Float> {
        // Top strip (y in 0..79): 16-step gray wedge from -4 EV to +2 EV
        if (y < 80) {
            val step = (x * 16) / W
            val ev = -4.0f + step * (6.0f / 15.0f)
            val v = MID_GRAY_LINEAR * 2.0f.pow(ev)
            return Triple(v, v, v)
        }
        // Middle strip (y in 80..255): 24 ColorChecker patches (6 cols x 4 rows)
        if (y < 256) {
            val row = ((y - 80) * 4) / 176
            val col = (x * 6) / W
            val idx = (row * 6 + col).coerceIn(0, 23)
            val rgb = COLORCHECKER_SRGB[idx]
            return Triple(
                srgbToLinear(rgb[0] / 255f),
                srgbToLinear(rgb[1] / 255f),
                srgbToLinear(rgb[2] / 255f)
            )
        }
        // Bottom-left (x < 256, y >= 256): uniform 18% gray field for grain/FFT checks
        if (x < 256) {
            return Triple(MID_GRAY_LINEAR, MID_GRAY_LINEAR, MID_GRAY_LINEAR)
        }
        // Bottom-right (x >= 256, y >= 256): dark field + bright circular hotspot for halation/mask checks
        val dx = x - 384
        val dy = y - 416
        return if (dx * dx + dy * dy <= 28 * 28) {
            Triple(0.95f, 0.95f, 0.95f)
        } else {
            Triple(0.005f, 0.005f, 0.005f)
        }
    }

    private fun srgbToLinear(c: Float): Float =
        if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)

    private data class ParityMetrics(val psnrDb: Double, val meanAbsDiff255: Double, val maxAbsDiff255: Int)
    private data class GrainStats(val meanDrift255: Double, val rgbCastDrift255: Double, val lineCorrRatio: Double)

    private fun compareBitmaps(cpu: Bitmap, gpu: Bitmap): ParityMetrics {
        val n = W * H
        val p1 = IntArray(n)
        val p2 = IntArray(n)
        cpu.getPixels(p1, 0, W, 0, 0, W, H)
        gpu.getPixels(p2, 0, W, 0, 0, W, H)

        var mseSum = 0.0
        var absSum = 0L
        var maxDiff = 0
        for (i in 0 until n) {
            val c1 = p1[i]
            val c2 = p2[i]
            val dr = abs(Color.red(c1) - Color.red(c2))
            val dg = abs(Color.green(c1) - Color.green(c2))
            val db = abs(Color.blue(c1) - Color.blue(c2))
            mseSum += dr * dr + dg * dg + db * db
            absSum += dr + dg + db
            maxDiff = max(maxDiff, max(dr, max(dg, db)))
        }
        val mse = mseSum / (n * 3.0)
        val psnr = if (mse <= 1e-9) 99.0 else 10.0 * log10((255.0 * 255.0) / mse)
        return ParityMetrics(psnr, absSum / (n * 3.0), maxDiff)
    }

    private fun analyzeFlatGrayGrain(off: Bitmap, on: Bitmap, x0: Int, y0: Int, x1: Int, y1: Int): GrainStats {
        val rw = x1 - x0
        val rh = y1 - y0
        val pOff = IntArray(rw * rh)
        val pOn = IntArray(rw * rh)
        off.getPixels(pOff, 0, rw, x0, y0, rw, rh)
        on.getPixels(pOn, 0, rw, x0, y0, rw, rh)

        var offR = 0.0; var offG = 0.0; var offB = 0.0
        var onR = 0.0; var onG = 0.0; var onB = 0.0
        val lumaOn = DoubleArray(rw * rh)
        for (i in pOff.indices) {
            offR += Color.red(pOff[i]); offG += Color.green(pOff[i]); offB += Color.blue(pOff[i])
            val r = Color.red(pOn[i]).toDouble()
            val g = Color.green(pOn[i]).toDouble()
            val b = Color.blue(pOn[i]).toDouble()
            onR += r; onG += g; onB += b
            lumaOn[i] = 0.2126 * r + 0.7152 * g + 0.0722 * b
        }
        val count = pOff.size.toDouble()
        val meanOffL = (0.2126 * offR + 0.7152 * offG + 0.0722 * offB) / count
        val meanOnL = (0.2126 * onR + 0.7152 * onG + 0.0722 * onB) / count
        val meanDrift = abs(meanOnL - meanOffL)
        val castDrift = max(
            abs(onR / count - offR / count),
            max(abs(onG / count - offG / count), abs(onB / count - offB / count))
        )

        var varSum = 0.0
        val rowMeans = DoubleArray(rh)
        val colMeans = DoubleArray(rw)
        for (y in 0 until rh) {
            var rSum = 0.0
            for (x in 0 until rw) {
                val res = lumaOn[y * rw + x] - meanOnL
                varSum += res * res
                rSum += res
                colMeans[x] += res
            }
            rowMeans[y] = rSum / rw
        }
        for (x in 0 until rw) colMeans[x] /= rh
        val pixelStd = sqrt(varSum / count)
        val rowStd = sqrt(rowMeans.sumOf { it * it } / rh)
        val colStd = sqrt(colMeans.sumOf { it * it } / rw)
        val lineCorrRatio = max(rowStd, colStd) / (pixelStd + 1e-6)
        return GrainStats(meanDrift, castDrift, lineCorrRatio)
    }

    private fun sampleMeanRgb(bmp: Bitmap, x0: Int, y0: Int, x1: Int, y1: Int): Triple<Double, Double, Double> {
        val rw = x1 - x0
        val rh = y1 - y0
        val px = IntArray(rw * rh)
        bmp.getPixels(px, 0, rw, x0, y0, rw, rh)
        var r = 0.0; var g = 0.0; var b = 0.0
        for (c in px) {
            r += Color.red(c); g += Color.green(c); b += Color.blue(c)
        }
        val n = px.size.toDouble()
        return Triple(r / n, g / n, b / n)
    }

    private fun saveArtifacts(tag: String, cpu: Bitmap, gpu: Bitmap, m: ParityMetrics) {
        saveSinglePng("${tag}_cpu.png", cpu)
        saveSinglePng("${tag}_gpu.png", gpu)

        val diffBmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val p1 = IntArray(W * H)
        val p2 = IntArray(W * H)
        val pDiff = IntArray(W * H)
        cpu.getPixels(p1, 0, W, 0, 0, W, H)
        gpu.getPixels(p2, 0, W, 0, 0, W, H)
        for (i in p1.indices) {
            val dr = (abs(Color.red(p1[i]) - Color.red(p2[i])) * 10).coerceIn(0, 255)
            val dg = (abs(Color.green(p1[i]) - Color.green(p2[i])) * 10).coerceIn(0, 255)
            val db = (abs(Color.blue(p1[i]) - Color.blue(p2[i])) * 10).coerceIn(0, 255)
            pDiff[i] = Color.rgb(dr, dg, db)
        }
        diffBmp.setPixels(pDiff, 0, W, 0, 0, W, H)
        saveSinglePng("${tag}_diff10x.png", diffBmp)
        diffBmp.recycle()

        reportEntries.put(JSONObject().apply {
            put("name", tag)
            put("psnrDb", m.psnrDb)
            put("meanAbsDiff255", m.meanAbsDiff255)
            put("maxAbsDiff255", m.maxAbsDiff255)
        })
    }

    private fun saveSinglePng(name: String, bmp: Bitmap) {
        FileOutputStream(File(artifactDir, name)).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    private fun writeSummaryReport(suiteName: String) {
        val file = File(artifactDir, "parity_report_${suiteName}.json")
        file.writeText(reportEntries.toString(2))
    }
}
