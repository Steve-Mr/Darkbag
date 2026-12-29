package top.maary.darkbag.processor

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LutGlShaderPipelineTest {

    @Test
    fun getGamutMatrixMatchesSurfaceProcessorFacadeAndIsFinite() {
        for (logType in 0..12) {
            val fromPipeline = LutGlShaderPipeline.getGamutMatrix(logType)
            val fromFacade = LutSurfaceProcessor.getGamutMatrix(logType)
            assertEquals(9, fromPipeline.size)
            assertArrayEquals(fromPipeline, fromFacade, 1e-6f)
            assertTrue("Matrix entries for logType=$logType must be finite", fromPipeline.all { it.isFinite() })
        }

        // Distinct gamuts for Arri LogC3 (1), F-Log2 (3), S-Log3 (5), V-Log (7), Rec.709 (0)
        val rec709 = LutGlShaderPipeline.getGamutMatrix(0)
        val logC3 = LutGlShaderPipeline.getGamutMatrix(1)
        val flog2 = LutGlShaderPipeline.getGamutMatrix(3)
        val slog3 = LutGlShaderPipeline.getGamutMatrix(5)
        val vlog = LutGlShaderPipeline.getGamutMatrix(7)

        assertFalse(rec709.contentEquals(logC3))
        assertFalse(logC3.contentEquals(flog2))
        assertFalse(flog2.contentEquals(slog3))
        assertFalse(slog3.contentEquals(vlog))
    }

    @Test
    fun computeAspectScaleHandlesUnrotatedRotatedAndInvalidDimensions() {
        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f
        )
        // Wider input (16:9 = 1.777) into square target (1:1) -> scaleX = 16/9, scaleY = 1
        val wider = LutGlShaderPipeline.computeAspectScale(1000, 1000, 1600, 900, identity)
        assertEquals(16f / 9f, wider.first, 1e-4f)
        assertEquals(1f, wider.second, 1e-4f)

        // Taller input (3:4 = 0.75) into 1:1 target -> scaleX = 1, scaleY = 1/0.75
        val taller = LutGlShaderPipeline.computeAspectScale(1000, 1000, 900, 1200, identity)
        assertEquals(1f, taller.first, 1e-4f)
        assertEquals(4f / 3f, taller.second, 1e-4f)

        // 90-deg rotated transform swaps inputWidth & inputHeight
        val rot90 = floatArrayOf(
            0f, 1f, 0f, 0f,
            -1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f
        )
        val rotated = LutGlShaderPipeline.computeAspectScale(1080, 1920, 1920, 1080, rot90)
        assertEquals(1f, rotated.first, 1e-4f)
        assertEquals(1f, rotated.second, 1e-4f)

        // Zero dimensions safely return 1f, 1f
        val invalid = LutGlShaderPipeline.computeAspectScale(0, 1080, 1920, 1080, identity)
        assertEquals(1f, invalid.first, 1e-4f)
        assertEquals(1f, invalid.second, 1e-4f)
    }

    @Test
    fun shaderSourcesContainExpectedGlsl300UniformsAndFunctions() {
        assertTrue(LutGlShaderPipeline.VERTEX_SHADER_SRC.contains("#version 300 es"))
        assertTrue(LutGlShaderPipeline.VERTEX_SHADER_SRC.contains("uTextureMatrix"))
        assertTrue(LutGlShaderPipeline.PREVIEW_FRAGMENT_SHADER_SRC.contains("#version 300 es"))
        assertTrue(LutGlShaderPipeline.PREVIEW_FRAGMENT_SHADER_SRC.contains("uniform sampler3D uLut;"))
        assertTrue(LutGlShaderPipeline.PREVIEW_FRAGMENT_SHADER_SRC.contains("uniform int uFocusPeakingEnabled;"))
        assertTrue(LutGlShaderPipeline.PREVIEW_FRAGMENT_SHADER_SRC.contains("uniform int uColorEngineMode;"))
        assertTrue(LutGlShaderPipeline.PREVIEW_FRAGMENT_SHADER_SRC.contains("uniform mat3 uWbPreviewMatrix;"))
        assertTrue(LutGlShaderPipeline.PREVIEW_FRAGMENT_SHADER_SRC.contains("applyLogCurve"))
        assertTrue(LutGlShaderPipeline.PREVIEW_FRAGMENT_SHADER_SRC.contains("triangularDither"))
        assertTrue(LutGlShaderPipeline.RAW_FRAGMENT_SHADER_SRC.contains("#version 300 es"))
        assertTrue(LutGlShaderPipeline.RAW_FRAGMENT_SHADER_SRC.contains("uniform highp usampler2D uRawBayerTexture;"))
        assertTrue(LutGlShaderPipeline.RAW_FRAGMENT_SHADER_SRC.contains("uniform highp sampler2D uTexLsc;"))
        assertTrue(LutGlShaderPipeline.RAW_FRAGMENT_SHADER_SRC.contains("uniform int uHasLsc;"))
        assertTrue(LutGlShaderPipeline.RAW_FRAGMENT_SHADER_SRC.contains("uniform ivec2 uRawImageSize;"))
        assertTrue(LutGlShaderPipeline.RAW_FRAGMENT_SHADER_SRC.contains("float fetchBayerNorm("))
        assertFalse(
            "RAW shader must use per-pixel bilinear demosaicing rather than 2x2 superpixel snapping",
            LutGlShaderPipeline.RAW_FRAGMENT_SHADER_SRC.contains("coord = coord & ~1;")
        )
        assertTrue(LutGlShaderPipeline.RAW_FRAGMENT_SHADER_SRC.contains("applyLogCurve"))
        assertTrue(LutGlShaderPipeline.RAW_FRAGMENT_SHADER_SRC.contains("triangularDither"))
        assertTrue(LutGlShaderPipeline.FRAGMENT_SHADER_SRC.contains("#version 300 es"))
    }

    @Test
    fun computeWbPreviewMatrix_identityWhenNoOffset() {
        val matrix = LutGlShaderPipeline.computeWbPreviewMatrix(5500f, 0f, 5500f, 0f)
        assertEquals(9, matrix.size)
        val identity = floatArrayOf(
            1f, 0f, 0f,
            0f, 1f, 0f,
            0f, 0f, 1f
        )
        assertArrayEquals(identity, matrix, 1e-4f)
    }

    @Test
    fun computeWbPreviewMatrix_warmTargetYieldsRedDominanceAndLumaConservation() {
        // Target 7500K (rendering warm relative to 5500K scene) -> R > G > B, matching WhiteBalanceEngine
        val matrixColMajor = LutGlShaderPipeline.computeWbPreviewMatrix(
            liveTempK = 5500f,
            liveTint = 0f,
            targetTempK = 7500f,
            targetTint = 0f
        )
        // Transform neutral gray [1, 1, 1]^T by column-major 3x3 matrix:
        // R = m[0] + m[3] + m[6]
        // G = m[1] + m[4] + m[7]
        // B = m[2] + m[5] + m[8]
        val r = matrixColMajor[0] + matrixColMajor[3] + matrixColMajor[6]
        val g = matrixColMajor[1] + matrixColMajor[4] + matrixColMajor[7]
        val b = matrixColMajor[2] + matrixColMajor[5] + matrixColMajor[8]

        assertTrue("Warm WB target must yield R > G, got R=$r, G=$g", r > g)
        assertTrue("Warm WB target must yield G > B, got G=$g, B=$b", g > b)

        // Check luminance conservation: Y = 0.2126 * R + 0.7152 * G + 0.0722 * B ~ 1.0 (+/- 0.03)
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        assertEquals(1.0f, luma, 0.03f)
    }

    @Test
    fun computeWbPreviewMatrix_coolTargetYieldsBlueDominanceAndLumaConservation() {
        // Target 3000K (rendering cool relative to 5500K scene) -> B > G > R, matching WhiteBalanceEngine
        val matrixColMajor = LutGlShaderPipeline.computeWbPreviewMatrix(
            liveTempK = 5500f,
            liveTint = 0f,
            targetTempK = 3000f,
            targetTint = 0f
        )
        val r = matrixColMajor[0] + matrixColMajor[3] + matrixColMajor[6]
        val g = matrixColMajor[1] + matrixColMajor[4] + matrixColMajor[7]
        val b = matrixColMajor[2] + matrixColMajor[5] + matrixColMajor[8]

        assertTrue("Cool WB target must yield B > G, got B=$b, G=$g", b > g)
        assertTrue("Cool WB target must yield G > R, got G=$g, R=$r", g > r)

        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        assertEquals(1.0f, luma, 0.03f)
    }

    @Test
    fun buildRawTransformMatrix_rotatesSensorCoordsAndAvoidsPortraitCrop() {
        fun transformUv(m: FloatArray, u: Float, v: Float): Pair<Float, Float> {
            val tx = m[0] * u + m[4] * v + m[12]
            val ty = m[1] * u + m[5] * v + m[13]
            return tx to ty
        }

        // 0 deg: screen top-left (u=0,v=1) -> sensor top-left (0,0); screen bottom-left (0,0) -> sensor bottom-left (0,1)
        val m0 = LutGlShaderPipeline.buildRawTransformMatrix(0)
        assertEquals(0f to 0f, transformUv(m0, 0f, 1f))
        assertEquals(1f to 0f, transformUv(m0, 1f, 1f))
        assertEquals(0f to 1f, transformUv(m0, 0f, 0f))
        assertEquals(1f to 1f, transformUv(m0, 1f, 0f))

        // 90 deg CW: screen top-left (0,1) -> sensor bottom-left (0,1); top-right (1,1) -> sensor top-left (0,0)
        val m90 = LutGlShaderPipeline.buildRawTransformMatrix(90)
        assertEquals(0f to 1f, transformUv(m90, 0f, 1f))
        assertEquals(0f to 0f, transformUv(m90, 1f, 1f))
        assertEquals(1f to 1f, transformUv(m90, 0f, 0f))
        assertEquals(1f to 0f, transformUv(m90, 1f, 0f))

        // 180 deg: screen top-left (0,1) -> sensor bottom-right (1,1)
        val m180 = LutGlShaderPipeline.buildRawTransformMatrix(180)
        assertEquals(1f to 1f, transformUv(m180, 0f, 1f))
        assertEquals(0f to 0f, transformUv(m180, 1f, 0f))

        // 270 deg: screen top-left (0,1) -> sensor top-right (1,0); top-right (1,1) -> sensor bottom-right (1,1)
        val m270 = LutGlShaderPipeline.buildRawTransformMatrix(270)
        assertEquals(1f to 0f, transformUv(m270, 0f, 1f))
        assertEquals(1f to 1f, transformUv(m270, 1f, 1f))
        assertEquals(0f to 0f, transformUv(m270, 0f, 0f))
        assertEquals(0f to 1f, transformUv(m270, 1f, 0f))

        // Landscape 4:3 RAW (1024x768) rotated 90/270 into portrait 3:4 encoder (768x1024) has zero crop (1f, 1f)
        val scale90 = LutGlShaderPipeline.computeAspectScale(768, 1024, 1024, 768, m90)
        assertEquals(1f, scale90.first, 1e-4f)
        assertEquals(1f, scale90.second, 1e-4f)

        val scale270 = LutGlShaderPipeline.computeAspectScale(768, 1024, 1024, 768, m270)
        assertEquals(1f, scale270.first, 1e-4f)
        assertEquals(1f, scale270.second, 1e-4f)
    }

    @Test
    fun colorEngineFallback_explicitlyMapsMode3ToAcesAndNeverRoutesMode4ToAces() {
        val expectedBranch = "uColorEngineMode == 3 ? applyAcesFit(linearRgb)"
        val unexpectedBranch = "uColorEngineMode == 2 ? applySonyUchimura(linearRgb, uPreviewGain) : applyAcesFit(linearRgb)"
        assertTrue(LutGlShaderPipeline.PREVIEW_FRAGMENT_SHADER_SRC.contains(expectedBranch))
        assertTrue(LutGlShaderPipeline.RAW_FRAGMENT_SHADER_SRC.contains(expectedBranch))
        assertFalse(LutGlShaderPipeline.PREVIEW_FRAGMENT_SHADER_SRC.contains(unexpectedBranch))
        assertFalse(LutGlShaderPipeline.RAW_FRAGMENT_SHADER_SRC.contains(unexpectedBranch))
    }

    @Test
    fun resolveSurfaceLook_keepsEncoderLookWhenPreviewDisabledAndSanitizesViewfinderMode4() {
        val flog2Gamut = LutGlShaderPipeline.getGamutMatrix(3)

        // Everyday / ModernFilm with preview disabled: encoder keeps full LUT/Log, viewfinder uses neutral
        val filmEncoder = LutSurfaceProcessor.resolveSurfaceLook(
            previewEnabled = false,
            isEncoder = true,
            lutSize = 33,
            logType = 3,
            gamutMatrix = flog2Gamut,
            colorEngineMode = ColorProcessor.COLOR_ENGINE_C41_FILM,
            tonePostLut = true
        )
        assertEquals(33, filmEncoder.lutSize)
        assertEquals(3, filmEncoder.logType)
        assertArrayEquals(flog2Gamut, filmEncoder.gamutMatrix, 1e-6f)
        assertEquals(ColorProcessor.COLOR_ENGINE_C41_FILM, filmEncoder.colorEngineMode)
        assertTrue(filmEncoder.tonePostLut)

        val filmViewfinder = LutSurfaceProcessor.resolveSurfaceLook(
            previewEnabled = false,
            isEncoder = false,
            lutSize = 33,
            logType = 3,
            gamutMatrix = flog2Gamut,
            colorEngineMode = ColorProcessor.COLOR_ENGINE_C41_FILM,
            tonePostLut = true
        )
        assertEquals(0, filmViewfinder.lutSize)
        assertEquals(0, filmViewfinder.logType)
        assertArrayEquals(LutGlShaderPipeline.IDENTITY_MATRIX_3X3, filmViewfinder.gamutMatrix, 1e-6f)
        assertEquals(2, filmViewfinder.colorEngineMode)
        assertFalse(filmViewfinder.tonePostLut)

        // Standard engine 1 with preview disabled preserves engine 1 on viewfinder
        val stdViewfinder = LutSurfaceProcessor.resolveSurfaceLook(
            previewEnabled = false,
            isEncoder = false,
            lutSize = 0,
            logType = 0,
            gamutMatrix = LutGlShaderPipeline.IDENTITY_MATRIX_3X3,
            colorEngineMode = 1,
            tonePostLut = false
        )
        assertEquals(1, stdViewfinder.colorEngineMode)

        // Preview enabled passes through Everyday LUT to both viewfinder and encoder
        val everydayViewfinder = LutSurfaceProcessor.resolveSurfaceLook(
            previewEnabled = true,
            isEncoder = false,
            lutSize = 64,
            logType = 3,
            gamutMatrix = flog2Gamut,
            colorEngineMode = 2,
            tonePostLut = false
        )
        assertEquals(64, everydayViewfinder.lutSize)
        assertEquals(3, everydayViewfinder.logType)
    }
}
