package top.maary.darkbag.processor

import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs

/**
 * OpenGL ES 3.0 shader pipeline for real-time camera preview & encoder rendering.
 *
 * Encapsulates:
 * - CIE XYZ wide-gamut conversion matrices matching native `ColorPipe.cpp`
 * - Vertex & fragment shader sources (Log curves, 3D LUT sampling, Color Engines, TPDF dithering, Focus Peaking)
 * - Program compilation/linking, 3D LUT `.cube` texture upload, and fullscreen quad drawing
 * - Decoupled Preview Shader Program (OES preview stream) and RAW Shader Program (2x2 superpixel Bayer GLES3)
 */
internal class LutGlShaderPipeline {

    data class PreviewToneParams(
        val exposure: Float = 0f,
        val contrast: Float = 0f,
        val saturation: Float = 0f,
        val highlights: Float = 0f,
        val shadows: Float = 0f,
        val whites: Float = 0f,
        val blacks: Float = 0f
    )

    private var previewProgram = 0
    private var rawProgram = 0
    private var vfGlowExtractProgram = 0
    private var vfGlowBlurProgram = 0
    private var vfExtTexLoc = -1
    private var vfExtMatLoc = -1
    private var vfExtWbLoc = -1
    private var vfExtDomLoc = -1
    private var vfExtGainLoc = -1
    private var vfExtExpLoc = -1
    private var vfExtOptLoc = -1
    private var vfExtPosHandle = -1
    private var vfExtTexHandle = -1
    private var vfBlurSrcLoc = -1
    private var vfBlurStepLoc = -1
    private var vfBlurPosHandle = -1
    private var vfBlurTexHandle = -1
    private var lutTextureId = 0
    private var dummyLutTextureId = 0
    private var blueNoiseTextureId = 0
    private var vfGlowFboA = 0
    private var vfGlowFboB = 0
    private var vfGlowTexA = 0
    private var vfGlowTexB = 0
    private var vfGlowW = 0
    private var vfGlowH = 0
    private var vfGlowCapable = true

    // Preview Program Locations
    private var previewScaleLoc = -1
    private var previewTextureLoc = -1
    private var previewTextureMatrixLoc = -1
    private var previewLutLoc = -1
    private var previewGamutMatrixLoc = -1
    private var previewLogTypeLoc = -1
    private var previewLutSizeLoc = -1
    private var previewColorEngineModeLoc = -1
    private var previewFocusPeakingLoc = -1
    private var previewTexelSizeLoc = -1
    private var previewGainLoc = -1
    private var previewWbPreviewMatrixLoc = -1
    private var previewInputDomainLoc = -1
    private var previewExposureLoc = -1
    private var previewContrastLoc = -1
    private var previewSaturationLoc = -1
    private var previewHighlightsLoc = -1
    private var previewShadowsLoc = -1
    private var previewWhitesLoc = -1
    private var previewBlacksLoc = -1
    private class DfUniformLocs(program: Int) {
        val sensMat = GLES30.glGetUniformLocation(program, "uDfSensMat")
        val dirMat = GLES30.glGetUniformLocation(program, "uDfDirMat")
        val dyeCrossMat = GLES30.glGetUniformLocation(program, "uDfDyeCrossMat")
        val printMat = GLES30.glGetUniformLocation(program, "uDfPrintMat")
        val dMin = GLES30.glGetUniformLocation(program, "uDfDMin")
        val dMax = GLES30.glGetUniformLocation(program, "uDfDMax")
        val kHd = GLES30.glGetUniformLocation(program, "uDfKHd")
        val e0 = GLES30.glGetUniformLocation(program, "uDfE0")
        val nu = GLES30.glGetUniformLocation(program, "uDfNu")
        val evShift = GLES30.glGetUniformLocation(program, "uDfEvShift")
        val dMask = GLES30.glGetUniformLocation(program, "uDfDMask")
        val baseAnchor = GLES30.glGetUniformLocation(program, "uDfBaseAnchor")
        val midRef = GLES30.glGetUniformLocation(program, "uDfMidRef")
        val negAnchor = GLES30.glGetUniformLocation(program, "uDfNegAnchor")
        val printerLights = GLES30.glGetUniformLocation(program, "uDfPrinterLights")
        val shadowTint = GLES30.glGetUniformLocation(program, "uDfShadowTint")
        val highlightTint = GLES30.glGetUniformLocation(program, "uDfHighlightTint")
        val lensOptics = GLES30.glGetUniformLocation(program, "uDfLensOptics")
        val texBlueNoise = GLES30.glGetUniformLocation(program, "uTexBlueNoise")
        val hasBlueNoise = GLES30.glGetUniformLocation(program, "uHasBlueNoise")
        val aspectRatio = GLES30.glGetUniformLocation(program, "uAspectRatio")
        val texOpticalGlow = GLES30.glGetUniformLocation(program, "uTexOpticalGlow")
        val hasOpticalGlow = GLES30.glGetUniformLocation(program, "uHasOpticalGlow")
        val applyOpticalGrain = GLES30.glGetUniformLocation(program, "uApplyOpticalGrain")

        fun upload(
            rt: top.maary.darkbag.pipeline.model.ResolvedDigitalFilmRuntime,
            opticalFinishActive: Boolean,
            aspect: Float,
            blueNoiseTex: Int,
            glowTex: Int
        ) {
            if (sensMat >= 0) GLES30.glUniformMatrix3fv(sensMat, 1, false, rt.mSensColMajor, 0)
            if (dirMat >= 0) GLES30.glUniformMatrix3fv(dirMat, 1, false, rt.mDirColMajor, 0)
            if (dyeCrossMat >= 0) GLES30.glUniformMatrix3fv(dyeCrossMat, 1, false, rt.dyeCrossColMajor, 0)
            if (printMat >= 0) GLES30.glUniformMatrix3fv(printMat, 1, false, rt.mPrintColMajor, 0)
            if (dMin >= 0) GLES30.glUniform4f(dMin, rt.dMin[0], rt.dMin[1], rt.dMin[2], rt.maskConsume)
            if (dMax >= 0) GLES30.glUniform4f(dMax, rt.dMax[0], rt.dMax[1], rt.dMax[2], rt.gammaPrintEff)
            if (kHd >= 0) GLES30.glUniform4f(kHd, rt.kHd[0], rt.kHd[1], rt.kHd[2], rt.blackLift)
            if (e0 >= 0) GLES30.glUniform4f(e0, rt.e0[0], rt.e0[1], rt.e0[2], rt.shoulderSoftness)
            if (nu >= 0) GLES30.glUniform4f(nu, rt.nu[0], rt.nu[1], rt.nu[2], rt.densityOffset)
            if (evShift >= 0) GLES30.glUniform4f(evShift, rt.evShiftEff[0], rt.evShiftEff[1], rt.evShiftEff[2], if (rt.mono) 1f else 0f)
            if (dMask >= 0) GLES30.glUniform4f(dMask, rt.dMask[0], rt.dMask[1], rt.dMask[2], rt.viewMode.toFloat())
            if (baseAnchor >= 0) GLES30.glUniform4f(baseAnchor, rt.dSeenBase[0], rt.dSeenBase[1], rt.dSeenBase[2], rt.grainEff)
            if (midRef >= 0) GLES30.glUniform4f(midRef, rt.dSeenMid18[0], rt.dSeenMid18[1], rt.dSeenMid18[2], 0f)
            if (negAnchor >= 0) GLES30.glUniform4f(negAnchor, rt.dAnchorNeg[0], rt.dAnchorNeg[1], rt.dAnchorNeg[2], 0f)
            if (printerLights >= 0) GLES30.glUniform3f(printerLights, rt.printerLights[0], rt.printerLights[1], rt.printerLights[2])
            if (shadowTint >= 0) GLES30.glUniform3f(shadowTint, rt.shadowTint[0], rt.shadowTint[1], rt.shadowTint[2])
            if (highlightTint >= 0) GLES30.glUniform3f(highlightTint, rt.highlightTint[0], rt.highlightTint[1], rt.highlightTint[2])
            if (lensOptics >= 0) {
                if (opticalFinishActive) {
                    GLES30.glUniform4f(lensOptics, rt.caStrength, rt.edgeSoftness, rt.vignette, 0f)
                } else {
                    GLES30.glUniform4f(lensOptics, 0f, 0f, 0f, 0f)
                }
            }
            if (aspectRatio >= 0) GLES30.glUniform1f(aspectRatio, aspect)
            if (applyOpticalGrain >= 0) GLES30.glUniform1i(applyOpticalGrain, if (opticalFinishActive) 1 else 0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
            if (opticalFinishActive && blueNoiseTex != 0) {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, blueNoiseTex)
                if (texBlueNoise >= 0) GLES30.glUniform1i(texBlueNoise, 3)
                if (hasBlueNoise >= 0) GLES30.glUniform1i(hasBlueNoise, 1)
            } else {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
                if (texBlueNoise >= 0) GLES30.glUniform1i(texBlueNoise, 3)
                if (hasBlueNoise >= 0) GLES30.glUniform1i(hasBlueNoise, 0)
            }
            GLES30.glActiveTexture(GLES30.GL_TEXTURE4)
            if (glowTex != 0) {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, glowTex)
                if (texOpticalGlow >= 0) GLES30.glUniform1i(texOpticalGlow, 4)
                if (hasOpticalGlow >= 0) GLES30.glUniform1i(hasOpticalGlow, 1)
            } else {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
                if (texOpticalGlow >= 0) GLES30.glUniform1i(texOpticalGlow, 4)
                if (hasOpticalGlow >= 0) GLES30.glUniform1i(hasOpticalGlow, 0)
            }
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        }
    }

    private var previewDfLocs: DfUniformLocs? = null
    private var previewPosHandle = -1
    private var previewTexHandle = -1

    // RAW Bayer Program Locations
    private var rawScaleLoc = -1
    private var rawTextureMatrixLoc = -1
    private var rawBayerTextureLoc = -1
    private var rawLutLoc = -1
    private var rawGamutMatrixLoc = -1
    private var rawLogTypeLoc = -1
    private var rawLutSizeLoc = -1
    private var rawColorEngineModeLoc = -1
    private var rawPreviewGainLoc = -1
    private var rawImageSizeLoc = -1
    private var rawCfaPatternLoc = -1
    private var rawBlackLevelLoc = -1
    private var rawWhiteLevelLoc = -1
    private var rawWbGainsLoc = -1
    private var rawCcmLoc = -1
    private var rawLscLoc = -1
    private var rawHasLscLoc = -1
    private var rawExposureLoc = -1
    private var rawContrastLoc = -1
    private var rawSaturationLoc = -1
    private var rawHighlightsLoc = -1
    private var rawShadowsLoc = -1
    private var rawWhitesLoc = -1
    private var rawBlacksLoc = -1
    private var rawDfLocs: DfUniformLocs? = null
    private var rawPosHandle = -1
    private var rawTexHandle = -1

    @Volatile private var previewGain = 1.0f
    @Volatile private var toneParams = PreviewToneParams()
    @Volatile private var digitalFilmRuntime =
        top.maary.darkbag.pipeline.model.DigitalFilmRuntimeResolver.resolve(
            top.maary.darkbag.pipeline.model.DigitalFilmRecipe.DEFAULT
        )
    private val lutOpticalFinishRuntime =
        top.maary.darkbag.pipeline.model.DigitalFilmRuntimeResolver.resolveLutOpticalFinish()

    private val vertexData = floatArrayOf(
        -1f, -1f, 0f, 0f,
         1f, -1f, 1f, 0f,
        -1f,  1f, 0f, 1f,
         1f,  1f, 1f, 1f
    )
    private val vertexBuffer: FloatBuffer = ByteBuffer.allocateDirect(vertexData.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .put(vertexData).also { it.position(0) }

    fun initProgramAndDummyLut() {
        createPreviewProgram()
        createRawProgram()
        createVfGlowPrograms()
        createDummyLut()
        createBlueNoiseTexture()
    }

    fun setPreviewGain(gain: Float) {
        previewGain = gain.coerceIn(1.0f, 8.0f)
    }

    fun setToneAdjustments(params: PreviewToneParams) {
        toneParams = params
    }

    fun setDigitalFilmRecipe(recipe: top.maary.darkbag.pipeline.model.DigitalFilmRecipe) {
        digitalFilmRuntime = top.maary.darkbag.pipeline.model.DigitalFilmRuntimeResolver.resolve(recipe)
    }

    fun uploadLutTexture(lutData: FloatArray, size: Int) {
        if (lutTextureId == 0) {
            val texs = IntArray(1)
            GLES30.glGenTextures(1, texs, 0)
            lutTextureId = texs[0]
        }
        configure3dTexture(lutTextureId, GLES30.GL_LINEAR)
        val buffer = ByteBuffer.allocateDirect(lutData.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(lutData)
        buffer.position(0)
        GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGB16F, size, size, size, 0, GLES30.GL_RGB, GLES30.GL_FLOAT, buffer)
    }

    fun drawFrame(
        targetWidth: Int,
        targetHeight: Int,
        inputWidth: Int,
        inputHeight: Int,
        inputTextureId: Int,
        transformMatrix: FloatArray,
        currentLutSize: Int,
        currentLogType: Int,
        currentGamutMatrix: FloatArray,
        currentColorEngineMode: Int,
        focusPeakingEnabled: Boolean,
        currentWbPreviewMatrix: FloatArray? = null,
        previewInputDomain: Int = 0
    ) {
        if (previewProgram == 0) return
        val isDfEngine = (currentColorEngineMode == 4 || currentColorEngineMode == 5)
        val opticalFinishActive = isDfEngine &&
            !(currentLogType > 0 && currentLutSize == 0) &&
            !(currentLutSize > 0 && currentColorEngineMode == 5)
        val activeRt = if (currentLutSize > 0) lutOpticalFinishRuntime else digitalFilmRuntime
        val activeWbMatrix = currentWbPreviewMatrix ?: IDENTITY_MATRIX_3X3
        val (scaleX, scaleY) = computeAspectScale(targetWidth, targetHeight, inputWidth, inputHeight, transformMatrix)

        var activeGlowTex = 0
        if (opticalFinishActive && (activeRt.glow > 0f || activeRt.halation > 0f)) {
            val gw = maxOf(1, targetWidth / 4)
            val gh = maxOf(1, targetHeight / 4)
            if (vfGlowExtractProgram != 0 && vfGlowBlurProgram != 0 && ensureVfGlowTargets(gw, gh)) {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, vfGlowFboA)
                GLES30.glViewport(0, 0, vfGlowW, vfGlowH)
                GLES30.glUseProgram(vfGlowExtractProgram)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, inputTextureId)
                if (vfExtTexLoc >= 0) GLES30.glUniform1i(vfExtTexLoc, 0)
                if (vfExtMatLoc >= 0) GLES30.glUniformMatrix4fv(vfExtMatLoc, 1, false, transformMatrix, 0)
                if (vfExtWbLoc >= 0) GLES30.glUniformMatrix3fv(vfExtWbLoc, 1, false, activeWbMatrix, 0)
                if (vfExtDomLoc >= 0) GLES30.glUniform1i(vfExtDomLoc, previewInputDomain)
                if (vfExtGainLoc >= 0) GLES30.glUniform1f(vfExtGainLoc, previewGain)
                if (vfExtExpLoc >= 0) GLES30.glUniform1f(vfExtExpLoc, toneParams.exposure)
                if (vfExtOptLoc >= 0) GLES30.glUniform4f(vfExtOptLoc, 0.5f, activeRt.glow, activeRt.halation, activeRt.grainEff)
                drawQuadWithHandles(vfExtPosHandle, vfExtTexHandle)

                GLES30.glUseProgram(vfGlowBlurProgram)
                val invW = 1.0f / vfGlowW.toFloat()
                val invH = 1.0f / vfGlowH.toFloat()
                for (r in floatArrayOf(1.5f, 3.5f)) {
                    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, vfGlowFboB)
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, vfGlowTexA)
                    if (vfBlurSrcLoc >= 0) GLES30.glUniform1i(vfBlurSrcLoc, 0)
                    if (vfBlurStepLoc >= 0) GLES30.glUniform2f(vfBlurStepLoc, invW * r, 0f)
                    drawQuadWithHandles(vfBlurPosHandle, vfBlurTexHandle)

                    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, vfGlowFboA)
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, vfGlowTexB)
                    if (vfBlurSrcLoc >= 0) GLES30.glUniform1i(vfBlurSrcLoc, 0)
                    if (vfBlurStepLoc >= 0) GLES30.glUniform2f(vfBlurStepLoc, 0f, invH * r)
                    drawQuadWithHandles(vfBlurPosHandle, vfBlurTexHandle)
                }
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                activeGlowTex = vfGlowTexA
            }
        }

        GLES30.glViewport(0, 0, targetWidth, targetHeight)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glUseProgram(previewProgram)

        if (previewScaleLoc >= 0) GLES30.glUniform2f(previewScaleLoc, scaleX, scaleY)
        if (previewWbPreviewMatrixLoc >= 0) GLES30.glUniformMatrix3fv(previewWbPreviewMatrixLoc, 1, false, activeWbMatrix, 0)
        if (previewInputDomainLoc >= 0) GLES30.glUniform1i(previewInputDomainLoc, previewInputDomain)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, inputTextureId)
        if (previewTextureLoc >= 0) GLES30.glUniform1i(previewTextureLoc, 0)
        if (previewTextureMatrixLoc >= 0) GLES30.glUniformMatrix4fv(previewTextureMatrixLoc, 1, false, transformMatrix, 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        val activeLutTex = if (currentLutSize > 0 && lutTextureId != 0) lutTextureId else dummyLutTextureId
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, activeLutTex)
        if (previewLutLoc >= 0) GLES30.glUniform1i(previewLutLoc, 1)

        if (previewGamutMatrixLoc >= 0) GLES30.glUniformMatrix3fv(previewGamutMatrixLoc, 1, false, currentGamutMatrix, 0)
        if (previewLogTypeLoc >= 0) GLES30.glUniform1i(previewLogTypeLoc, currentLogType)
        if (previewLutSizeLoc >= 0) GLES30.glUniform1i(previewLutSizeLoc, currentLutSize)
        if (previewColorEngineModeLoc >= 0) GLES30.glUniform1i(previewColorEngineModeLoc, currentColorEngineMode)
        if (previewFocusPeakingLoc >= 0) GLES30.glUniform1i(previewFocusPeakingLoc, if (focusPeakingEnabled) 1 else 0)
        if (previewGainLoc >= 0) GLES30.glUniform1f(previewGainLoc, previewGain)
        val tone = toneParams
        if (previewExposureLoc >= 0) GLES30.glUniform1f(previewExposureLoc, tone.exposure)
        if (previewContrastLoc >= 0) GLES30.glUniform1f(previewContrastLoc, tone.contrast)
        if (previewSaturationLoc >= 0) GLES30.glUniform1f(previewSaturationLoc, tone.saturation)
        if (previewHighlightsLoc >= 0) GLES30.glUniform1f(previewHighlightsLoc, tone.highlights)
        if (previewShadowsLoc >= 0) GLES30.glUniform1f(previewShadowsLoc, tone.shadows)
        if (previewWhitesLoc >= 0) GLES30.glUniform1f(previewWhitesLoc, tone.whites)
        if (previewBlacksLoc >= 0) GLES30.glUniform1f(previewBlacksLoc, tone.blacks)
        val aspect = targetWidth.toFloat() / maxOf(1, targetHeight).toFloat()
        previewDfLocs?.upload(activeRt, opticalFinishActive, aspect, blueNoiseTextureId, activeGlowTex)
        if (previewTexelSizeLoc >= 0) {
            val tw = if (inputWidth > 0) 1.0f / inputWidth.toFloat() else 1.0f / 1080f
            val th = if (inputHeight > 0) 1.0f / inputHeight.toFloat() else 1.0f / 1920f
            GLES30.glUniform2f(previewTexelSizeLoc, tw, th)
        }

        if (previewPosHandle >= 0) {
            vertexBuffer.position(0)
            GLES30.glVertexAttribPointer(previewPosHandle, 2, GLES30.GL_FLOAT, false, 4 * 4, vertexBuffer)
            GLES30.glEnableVertexAttribArray(previewPosHandle)
        }
        if (previewTexHandle >= 0) {
            vertexBuffer.position(2)
            GLES30.glVertexAttribPointer(previewTexHandle, 2, GLES30.GL_FLOAT, false, 4 * 4, vertexBuffer)
            GLES30.glEnableVertexAttribArray(previewTexHandle)
        }

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        if (previewPosHandle >= 0) GLES30.glDisableVertexAttribArray(previewPosHandle)
        if (previewTexHandle >= 0) GLES30.glDisableVertexAttribArray(previewTexHandle)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    fun drawRawFrame(
        targetWidth: Int,
        targetHeight: Int,
        frame: RawMotionFrame,
        rawBayerTextureId: Int,
        rawLscTextureId: Int = 0,
        currentLutSize: Int,
        currentLogType: Int,
        currentGamutMatrix: FloatArray,
        currentColorEngineMode: Int
    ) {
        if (rawProgram == 0) return
        GLES30.glViewport(0, 0, targetWidth, targetHeight)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glUseProgram(rawProgram)

        val rawTransform = buildRawTransformMatrix(frame.sensorOrientationDegrees)
        val (scaleX, scaleY) = computeAspectScale(
            targetWidth = targetWidth,
            targetHeight = targetHeight,
            inputWidth = frame.width,
            inputHeight = frame.height,
            transformMatrix = rawTransform
        )
        if (rawScaleLoc >= 0) GLES30.glUniform2f(rawScaleLoc, scaleX, scaleY)

        if (rawTextureMatrixLoc >= 0) GLES30.glUniformMatrix4fv(rawTextureMatrixLoc, 1, false, rawTransform, 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, rawBayerTextureId)
        if (rawBayerTextureLoc >= 0) GLES30.glUniform1i(rawBayerTextureLoc, 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        val activeLutTex = if (currentLutSize > 0 && lutTextureId != 0) lutTextureId else dummyLutTextureId
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, activeLutTex)
        if (rawLutLoc >= 0) GLES30.glUniform1i(rawLutLoc, 1)

        val hasLsc = rawLscTextureId != 0 &&
            frame.lensShadingMap != null &&
            frame.lensShadingRows > 1 &&
            frame.lensShadingCols > 1
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, if (hasLsc) rawLscTextureId else 0)
        if (rawLscLoc >= 0) GLES30.glUniform1i(rawLscLoc, 2)
        if (rawHasLscLoc >= 0) GLES30.glUniform1i(rawHasLscLoc, if (hasLsc) 1 else 0)

        if (rawImageSizeLoc >= 0) GLES30.glUniform2i(rawImageSizeLoc, frame.width, frame.height)
        if (rawCfaPatternLoc >= 0) GLES30.glUniform1i(rawCfaPatternLoc, frame.cfaPattern)
        if (rawBlackLevelLoc >= 0) {
            val bl = frame.blackLevel
            val bl0 = if (bl.isNotEmpty()) bl[0] else 64f
            val bl1 = if (bl.size > 1) bl[1] else bl0
            val bl2 = if (bl.size > 2) bl[2] else bl0
            val bl3 = if (bl.size > 3) bl[3] else bl1
            GLES30.glUniform4f(rawBlackLevelLoc, bl0, bl1, bl2, bl3)
        }
        if (rawWhiteLevelLoc >= 0) GLES30.glUniform1f(rawWhiteLevelLoc, frame.whiteLevel)
        if (rawWbGainsLoc >= 0) {
            val wb = frame.wbGains
            val gR = if (wb.isNotEmpty()) wb[0] else 1f
            val gG = if (wb.size > 1) wb[1] else 1f
            val gB = if (wb.size > 2) wb[2] else 1f
            GLES30.glUniform3f(rawWbGainsLoc, gR, gG, gB)
        }
        if (rawCcmLoc >= 0) GLES30.glUniformMatrix3fv(rawCcmLoc, 1, false, frame.dngCcm, 0)

        if (rawGamutMatrixLoc >= 0) GLES30.glUniformMatrix3fv(rawGamutMatrixLoc, 1, false, currentGamutMatrix, 0)
        if (rawLogTypeLoc >= 0) GLES30.glUniform1i(rawLogTypeLoc, currentLogType)
        if (rawLutSizeLoc >= 0) GLES30.glUniform1i(rawLutSizeLoc, currentLutSize)
        if (rawColorEngineModeLoc >= 0) GLES30.glUniform1i(rawColorEngineModeLoc, currentColorEngineMode)
        if (rawPreviewGainLoc >= 0) GLES30.glUniform1f(rawPreviewGainLoc, previewGain)
        val tone = toneParams
        if (rawExposureLoc >= 0) GLES30.glUniform1f(rawExposureLoc, tone.exposure)
        if (rawContrastLoc >= 0) GLES30.glUniform1f(rawContrastLoc, tone.contrast)
        if (rawSaturationLoc >= 0) GLES30.glUniform1f(rawSaturationLoc, tone.saturation)
        if (rawHighlightsLoc >= 0) GLES30.glUniform1f(rawHighlightsLoc, tone.highlights)
        if (rawShadowsLoc >= 0) GLES30.glUniform1f(rawShadowsLoc, tone.shadows)
        if (rawWhitesLoc >= 0) GLES30.glUniform1f(rawWhitesLoc, tone.whites)
        if (rawBlacksLoc >= 0) GLES30.glUniform1f(rawBlacksLoc, tone.blacks)
        val isDfEngine = (currentColorEngineMode == 4 || currentColorEngineMode == 5)
        val opticalFinishActive = isDfEngine &&
            !(currentLogType > 0 && currentLutSize == 0) &&
            !(currentLutSize > 0 && currentColorEngineMode == 5)
        val activeRt = if (currentLutSize > 0) lutOpticalFinishRuntime else digitalFilmRuntime
        val aspect = targetWidth.toFloat() / maxOf(1, targetHeight).toFloat()
        rawDfLocs?.upload(activeRt, opticalFinishActive, aspect, blueNoiseTextureId, 0)

        if (rawPosHandle >= 0) {
            vertexBuffer.position(0)
            GLES30.glVertexAttribPointer(rawPosHandle, 2, GLES30.GL_FLOAT, false, 4 * 4, vertexBuffer)
            GLES30.glEnableVertexAttribArray(rawPosHandle)
        }
        if (rawTexHandle >= 0) {
            vertexBuffer.position(2)
            GLES30.glVertexAttribPointer(rawTexHandle, 2, GLES30.GL_FLOAT, false, 4 * 4, vertexBuffer)
            GLES30.glEnableVertexAttribArray(rawTexHandle)
        }

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        if (rawPosHandle >= 0) GLES30.glDisableVertexAttribArray(rawPosHandle)
        if (rawTexHandle >= 0) GLES30.glDisableVertexAttribArray(rawTexHandle)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    fun releaseGlResources() {
        if (previewProgram != 0) {
            GLES30.glDeleteProgram(previewProgram)
            previewProgram = 0
        }
        if (rawProgram != 0) {
            GLES30.glDeleteProgram(rawProgram)
            rawProgram = 0
        }
        if (vfGlowExtractProgram != 0) {
            GLES30.glDeleteProgram(vfGlowExtractProgram)
            vfGlowExtractProgram = 0
        }
        if (vfGlowBlurProgram != 0) {
            GLES30.glDeleteProgram(vfGlowBlurProgram)
            vfGlowBlurProgram = 0
        }
        vfExtTexLoc = -1; vfExtMatLoc = -1; vfExtWbLoc = -1; vfExtDomLoc = -1
        vfExtGainLoc = -1; vfExtExpLoc = -1; vfExtOptLoc = -1
        vfExtPosHandle = -1; vfExtTexHandle = -1
        vfBlurSrcLoc = -1; vfBlurStepLoc = -1; vfBlurPosHandle = -1; vfBlurTexHandle = -1
        releaseVfGlowTargets()
        val textures = IntArray(3)
        var count = 0
        if (lutTextureId != 0) textures[count++] = lutTextureId
        if (dummyLutTextureId != 0) textures[count++] = dummyLutTextureId
        if (blueNoiseTextureId != 0) textures[count++] = blueNoiseTextureId
        if (count > 0) GLES30.glDeleteTextures(count, textures, 0)
        lutTextureId = 0
        dummyLutTextureId = 0
        blueNoiseTextureId = 0
    }

    private fun drawQuadWithHandles(pos: Int, tex: Int) {
        if (pos >= 0) {
            vertexBuffer.position(0)
            GLES30.glVertexAttribPointer(pos, 2, GLES30.GL_FLOAT, false, 4 * 4, vertexBuffer)
            GLES30.glEnableVertexAttribArray(pos)
        }
        if (tex >= 0) {
            vertexBuffer.position(2)
            GLES30.glVertexAttribPointer(tex, 2, GLES30.GL_FLOAT, false, 4 * 4, vertexBuffer)
            GLES30.glEnableVertexAttribArray(tex)
        }
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        if (pos >= 0) GLES30.glDisableVertexAttribArray(pos)
        if (tex >= 0) GLES30.glDisableVertexAttribArray(tex)
    }

    private fun createBlueNoiseTexture() {
        if (blueNoiseTextureId != 0) return
        val texs = IntArray(1)
        GLES30.glGenTextures(1, texs, 0)
        blueNoiseTextureId = texs[0]
        if (blueNoiseTextureId == 0) return
        val bytes = top.maary.darkbag.pipeline.model.DigitalFilmRuntimeResolver.generateTileableBlueNoise128()
        val buf = ByteBuffer.allocateDirect(bytes.size).put(bytes)
        buf.position(0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, blueNoiseTextureId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_REPEAT)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, 128, 128, 0, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, buf)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    private fun ensureVfGlowTargets(w: Int, h: Int): Boolean {
        if (!vfGlowCapable || w <= 0 || h <= 0) return false
        if (vfGlowFboA != 0 && vfGlowFboB != 0 && vfGlowTexA != 0 && vfGlowTexB != 0 && vfGlowW == w && vfGlowH == h) {
            return true
        }
        if (allocateVfGlowTargets(w, h, GLES30.GL_RGBA16F, GLES30.GL_HALF_FLOAT)) {
            return true
        }
        drainGlErrors()
        if (allocateVfGlowTargets(w, h, GLES30.GL_RGBA8, GLES30.GL_UNSIGNED_BYTE)) {
            return true
        }
        drainGlErrors()
        vfGlowCapable = false
        return false
    }

    private fun allocateVfGlowTargets(w: Int, h: Int, internalFormat: Int, type: Int): Boolean {
        releaseVfGlowTargets()
        val fbos = IntArray(2)
        val texs = IntArray(2)
        GLES30.glGenFramebuffers(2, fbos, 0)
        GLES30.glGenTextures(2, texs, 0)
        vfGlowFboA = fbos[0]; vfGlowFboB = fbos[1]
        vfGlowTexA = texs[0]; vfGlowTexB = texs[1]
        for (i in 0 until 2) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texs[i])
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, internalFormat, w, h, 0, GLES30.GL_RGBA, type, null)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbos[i])
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texs[i], 0)
            if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
                releaseVfGlowTargets()
                return false
            }
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        vfGlowW = w; vfGlowH = h
        return true
    }

    private fun drainGlErrors() {
        while (GLES30.glGetError() != GLES30.GL_NO_ERROR) {
            // Drain any transient GL error before fallback
        }
    }

    private fun releaseVfGlowTargets() {
        val fbos = intArrayOf(vfGlowFboA, vfGlowFboB).filter { it != 0 }.toIntArray()
        if (fbos.isNotEmpty()) GLES30.glDeleteFramebuffers(fbos.size, fbos, 0)
        val texs = intArrayOf(vfGlowTexA, vfGlowTexB).filter { it != 0 }.toIntArray()
        if (texs.isNotEmpty()) GLES30.glDeleteTextures(texs.size, texs, 0)
        vfGlowFboA = 0; vfGlowFboB = 0
        vfGlowTexA = 0; vfGlowTexB = 0
        vfGlowW = 0; vfGlowH = 0
    }

    private fun linkProgram(vShader: Int, fShader: Int, label: String): Int {
        if (vShader == 0 || fShader == 0) return 0
        val prog = GLES30.glCreateProgram()
        if (prog == 0) return 0
        GLES30.glAttachShader(prog, vShader)
        GLES30.glAttachShader(prog, fShader)
        GLES30.glLinkProgram(prog)
        val linked = IntArray(1)
        GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, linked, 0)
        if (linked[0] == 0) {
            Log.e("LutSurfaceProcessor", "$label link error: " + GLES30.glGetProgramInfoLog(prog))
            GLES30.glDeleteProgram(prog)
            return 0
        }
        return prog
    }

    private fun createVfGlowPrograms() {
        val vs = loadShader(GLES30.GL_VERTEX_SHADER, VF_QUAD_VERTEX_SHADER_SRC)
        val fsExt = loadShader(GLES30.GL_FRAGMENT_SHADER, VF_GLOW_EXTRACT_FRAGMENT_SHADER_SRC)
        vfGlowExtractProgram = linkProgram(vs, fsExt, "vfGlowExtract")
        val fsBlur = loadShader(GLES30.GL_FRAGMENT_SHADER, VF_GLOW_BLUR_FRAGMENT_SHADER_SRC)
        vfGlowBlurProgram = linkProgram(vs, fsBlur, "vfGlowBlur")
        if (vs != 0) GLES30.glDeleteShader(vs)
        if (fsExt != 0) GLES30.glDeleteShader(fsExt)
        if (fsBlur != 0) GLES30.glDeleteShader(fsBlur)

        if (vfGlowExtractProgram != 0) {
            vfExtTexLoc = GLES30.glGetUniformLocation(vfGlowExtractProgram, "uTexture")
            vfExtMatLoc = GLES30.glGetUniformLocation(vfGlowExtractProgram, "uTextureMatrix")
            vfExtWbLoc = GLES30.glGetUniformLocation(vfGlowExtractProgram, "uWbPreviewMatrix")
            vfExtDomLoc = GLES30.glGetUniformLocation(vfGlowExtractProgram, "uPreviewInputDomain")
            vfExtGainLoc = GLES30.glGetUniformLocation(vfGlowExtractProgram, "uPreviewGain")
            vfExtExpLoc = GLES30.glGetUniformLocation(vfGlowExtractProgram, "uExposure")
            vfExtOptLoc = GLES30.glGetUniformLocation(vfGlowExtractProgram, "uDfOptics")
            vfExtPosHandle = GLES30.glGetAttribLocation(vfGlowExtractProgram, "aPosition")
            vfExtTexHandle = GLES30.glGetAttribLocation(vfGlowExtractProgram, "aTexCoord")
        }
        if (vfGlowBlurProgram != 0) {
            vfBlurSrcLoc = GLES30.glGetUniformLocation(vfGlowBlurProgram, "uTexSrc")
            vfBlurStepLoc = GLES30.glGetUniformLocation(vfGlowBlurProgram, "uTexelStep")
            vfBlurPosHandle = GLES30.glGetAttribLocation(vfGlowBlurProgram, "aPosition")
            vfBlurTexHandle = GLES30.glGetAttribLocation(vfGlowBlurProgram, "aTexCoord")
        }
    }

    private fun configure3dTexture(textureId: Int, filter: Int) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, textureId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, filter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, filter)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
    }

    private fun createDummyLut() {
        val texs = IntArray(1)
        GLES30.glGenTextures(1, texs, 0)
        dummyLutTextureId = texs[0]
        configure3dTexture(dummyLutTextureId, GLES30.GL_NEAREST)
        val size = 2
        val buffer = ByteBuffer.allocateDirect(size * size * size * 3 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (i in 0 until size * size * size * 3) buffer.put(0f)
        buffer.position(0)
        GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGB16F, size, size, size, 0, GLES30.GL_RGB, GLES30.GL_FLOAT, buffer)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, 0)
    }

    private fun createPreviewProgram() {
        val vShader = loadShader(GLES30.GL_VERTEX_SHADER, VERTEX_SHADER_SRC)
        val fShader = loadShader(GLES30.GL_FRAGMENT_SHADER, PREVIEW_FRAGMENT_SHADER_SRC)

        previewProgram = linkProgram(vShader, fShader, "previewProgram")
        if (vShader != 0) GLES30.glDeleteShader(vShader)
        if (fShader != 0) GLES30.glDeleteShader(fShader)
        if (previewProgram == 0) return

        previewScaleLoc = GLES30.glGetUniformLocation(previewProgram, "uScale")
        previewTextureLoc = GLES30.glGetUniformLocation(previewProgram, "uTexture")
        previewTextureMatrixLoc = GLES30.glGetUniformLocation(previewProgram, "uTextureMatrix")
        previewLutLoc = GLES30.glGetUniformLocation(previewProgram, "uLut")
        previewGamutMatrixLoc = GLES30.glGetUniformLocation(previewProgram, "uGamutMatrix")
        previewLogTypeLoc = GLES30.glGetUniformLocation(previewProgram, "uLogType")
        previewLutSizeLoc = GLES30.glGetUniformLocation(previewProgram, "uLutSize")
        previewColorEngineModeLoc = GLES30.glGetUniformLocation(previewProgram, "uColorEngineMode")
        previewFocusPeakingLoc = GLES30.glGetUniformLocation(previewProgram, "uFocusPeakingEnabled")
        previewTexelSizeLoc = GLES30.glGetUniformLocation(previewProgram, "uTexelSize")
        previewGainLoc = GLES30.glGetUniformLocation(previewProgram, "uPreviewGain")
        previewWbPreviewMatrixLoc = GLES30.glGetUniformLocation(previewProgram, "uWbPreviewMatrix")
        previewInputDomainLoc = GLES30.glGetUniformLocation(previewProgram, "uPreviewInputDomain")
        previewExposureLoc = GLES30.glGetUniformLocation(previewProgram, "uExposure")
        previewContrastLoc = GLES30.glGetUniformLocation(previewProgram, "uContrast")
        previewSaturationLoc = GLES30.glGetUniformLocation(previewProgram, "uSaturation")
        previewHighlightsLoc = GLES30.glGetUniformLocation(previewProgram, "uHighlights")
        previewShadowsLoc = GLES30.glGetUniformLocation(previewProgram, "uShadows")
        previewWhitesLoc = GLES30.glGetUniformLocation(previewProgram, "uWhites")
        previewBlacksLoc = GLES30.glGetUniformLocation(previewProgram, "uBlacks")
        val dfLocs = DfUniformLocs(previewProgram)
        previewDfLocs = dfLocs

        previewPosHandle = GLES30.glGetAttribLocation(previewProgram, "aPosition")
        previewTexHandle = GLES30.glGetAttribLocation(previewProgram, "aTexCoord")

        GLES30.glUseProgram(previewProgram)
        if (previewTextureLoc >= 0) GLES30.glUniform1i(previewTextureLoc, 0)
        if (previewLutLoc >= 0) GLES30.glUniform1i(previewLutLoc, 1)
        if (dfLocs.texBlueNoise >= 0) GLES30.glUniform1i(dfLocs.texBlueNoise, 3)
        if (dfLocs.texOpticalGlow >= 0) GLES30.glUniform1i(dfLocs.texOpticalGlow, 4)
        GLES30.glUseProgram(0)
    }

    private fun createRawProgram() {
        val vShader = loadShader(GLES30.GL_VERTEX_SHADER, VERTEX_SHADER_SRC)
        val fShader = loadShader(GLES30.GL_FRAGMENT_SHADER, RAW_FRAGMENT_SHADER_SRC)

        rawProgram = linkProgram(vShader, fShader, "rawProgram")
        if (vShader != 0) GLES30.glDeleteShader(vShader)
        if (fShader != 0) GLES30.glDeleteShader(fShader)
        if (rawProgram == 0) return

        rawScaleLoc = GLES30.glGetUniformLocation(rawProgram, "uScale")
        rawTextureMatrixLoc = GLES30.glGetUniformLocation(rawProgram, "uTextureMatrix")
        rawBayerTextureLoc = GLES30.glGetUniformLocation(rawProgram, "uRawBayerTexture")
        rawLutLoc = GLES30.glGetUniformLocation(rawProgram, "uLut")
        rawGamutMatrixLoc = GLES30.glGetUniformLocation(rawProgram, "uGamutMatrix")
        rawLogTypeLoc = GLES30.glGetUniformLocation(rawProgram, "uLogType")
        rawLutSizeLoc = GLES30.glGetUniformLocation(rawProgram, "uLutSize")
        rawColorEngineModeLoc = GLES30.glGetUniformLocation(rawProgram, "uColorEngineMode")
        rawPreviewGainLoc = GLES30.glGetUniformLocation(rawProgram, "uPreviewGain")
        rawImageSizeLoc = GLES30.glGetUniformLocation(rawProgram, "uRawImageSize")
        rawCfaPatternLoc = GLES30.glGetUniformLocation(rawProgram, "uRawCfaPattern")
        rawBlackLevelLoc = GLES30.glGetUniformLocation(rawProgram, "uRawBlackLevel")
        rawWhiteLevelLoc = GLES30.glGetUniformLocation(rawProgram, "uRawWhiteLevel")
        rawWbGainsLoc = GLES30.glGetUniformLocation(rawProgram, "uRawWbGains")
        rawCcmLoc = GLES30.glGetUniformLocation(rawProgram, "uRawCcm")
        rawLscLoc = GLES30.glGetUniformLocation(rawProgram, "uTexLsc")
        rawHasLscLoc = GLES30.glGetUniformLocation(rawProgram, "uHasLsc")
        rawExposureLoc = GLES30.glGetUniformLocation(rawProgram, "uExposure")
        rawContrastLoc = GLES30.glGetUniformLocation(rawProgram, "uContrast")
        rawSaturationLoc = GLES30.glGetUniformLocation(rawProgram, "uSaturation")
        rawHighlightsLoc = GLES30.glGetUniformLocation(rawProgram, "uHighlights")
        rawShadowsLoc = GLES30.glGetUniformLocation(rawProgram, "uShadows")
        rawWhitesLoc = GLES30.glGetUniformLocation(rawProgram, "uWhites")
        rawBlacksLoc = GLES30.glGetUniformLocation(rawProgram, "uBlacks")
        val dfLocs = DfUniformLocs(rawProgram)
        rawDfLocs = dfLocs

        rawPosHandle = GLES30.glGetAttribLocation(rawProgram, "aPosition")
        rawTexHandle = GLES30.glGetAttribLocation(rawProgram, "aTexCoord")

        GLES30.glUseProgram(rawProgram)
        if (rawBayerTextureLoc >= 0) GLES30.glUniform1i(rawBayerTextureLoc, 0)
        if (rawLutLoc >= 0) GLES30.glUniform1i(rawLutLoc, 1)
        if (rawLscLoc >= 0) GLES30.glUniform1i(rawLscLoc, 2)
        if (dfLocs.texBlueNoise >= 0) GLES30.glUniform1i(dfLocs.texBlueNoise, 3)
        if (dfLocs.texOpticalGlow >= 0) GLES30.glUniform1i(dfLocs.texOpticalGlow, 4)
        GLES30.glUseProgram(0)
    }

    private fun loadShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            Log.e("LutSurfaceProcessor", "Shader Error: " + GLES30.glGetShaderInfoLog(shader))
            return 0
        }
        return shader
    }

    companion object {
        val IDENTITY_MATRIX_3X3 = floatArrayOf(
            1f, 0f, 0f,
            0f, 1f, 0f,
            0f, 0f, 1f
        )

        val IDENTITY_MATRIX_4X4 = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f
        )

        /**
         * Computes OpenGL sRGB CAT16 incremental preview matrix (Section 4.3.2):
         * M_preview_wb = M_XYZ_to_sRGB_D65 * M_CAT16_adapt(W_target -> W_live)_luma_norm * M_sRGB_D65_to_XYZ
         * Returns column-major 3x3 matrix for glUniformMatrix3fv.
         */
        fun computeWbPreviewMatrix(
            liveTempK: Float,
            liveTint: Float,
            targetTempK: Float,
            targetTint: Float
        ): FloatArray {
            if (kotlin.math.abs(liveTempK - targetTempK) < 1.0f && kotlin.math.abs(liveTint - targetTint) < 0.1f) {
                return IDENTITY_MATRIX_3X3.copyOf()
            }

            val (xTarget, yTarget) = SensorCalibrationHelper.tempTintToXy(targetTempK, targetTint)
            val wTarget = SensorCalibrationHelper.xyToXyz(xTarget, yTarget)

            val (xLive, yLive) = SensorCalibrationHelper.tempTintToXy(liveTempK, liveTint)
            val wLive = SensorCalibrationHelper.xyToXyz(xLive, yLive)

            val mCat = SensorCalibrationHelper.cat16AdaptMatrix(wTarget, wLive)
            // Normalize luminance against CIE D65 white point (0.95047, 1.00000, 1.08883)
            val yOut = mCat[3] * 0.95047f + mCat[4] * 1.0f + mCat[5] * 1.08883f
            val lumaScale = 1.0f / maxOf(0.1f, yOut)
            val mCatNorm = FloatArray(9) { i -> mCat[i] * lumaScale }

            val mInter = SensorCalibrationHelper.multiply3x3(M_XYZ_to_Rec709_D65, mCatNorm)
            val mRowMajor = SensorCalibrationHelper.multiply3x3(mInter, M_sRGB_D65_to_XYZ)

            val mColMajor = FloatArray(9)
            for (r in 0 until 3) {
                for (c in 0 until 3) {
                    mColMajor[c * 3 + r] = mRowMajor[r * 3 + c]
                }
            }
            return mColMajor
        }

        // Standard CIE XYZ and Gamut Matrices (Row-Major definitions matching ColorPipe.cpp)
        private val M_sRGB_D65_to_XYZ = floatArrayOf(0.41239080f, 0.35758434f, 0.18048079f, 0.21263901f, 0.71516868f, 0.07219232f, 0.01933082f, 0.11919478f, 0.95053215f)
        private val M_XYZ_to_AlexaWideGamut_D65 = floatArrayOf(1.78906555f, -0.48253386f, -0.20007579f, -0.63984866f, 1.39639996f, 0.19443229f, -0.04153155f, 0.08233537f, 0.87886848f)
        private val M_XYZ_to_Rec2020_D65 = floatArrayOf(1.71665119f, -0.35567078f, -0.25336628f, -0.66668435f, 1.61648124f, 0.01576855f, 0.01763986f, -0.04277061f, 0.94210312f)
        private val M_XYZ_to_SGamut3Cine_D65 = floatArrayOf(1.84677897f, -0.52598612f, -0.21054521f, -0.44415326f, 1.25944290f, 0.14939997f, 0.04085542f, 0.01564089f, 0.86820725f)
        private val M_XYZ_to_VGamut_D65 = floatArrayOf(1.59387222f, -0.31417914f, -0.18431177f, -0.51815173f, 1.35539124f, 0.12587867f, 0.01117945f, 0.00319413f, 0.90553536f)
        private val M_XYZ_to_Rec709_D65 = floatArrayOf(3.24096994f, -1.53738318f, -0.49861076f, -0.96924364f, 1.87596750f, 0.04155506f, 0.05563008f, -0.20397696f, 1.05697151f)

        private fun multiply3x3ToColMajor(aRowMajor: FloatArray, bRowMajor: FloatArray): FloatArray {
            val colMajor = FloatArray(9)
            for (r in 0 until 3) {
                for (c in 0 until 3) {
                    colMajor[c * 3 + r] = aRowMajor[r * 3] * bRowMajor[c] +
                        aRowMajor[r * 3 + 1] * bRowMajor[3 + c] +
                        aRowMajor[r * 3 + 2] * bRowMajor[6 + c]
                }
            }
            return colMajor
        }

        fun getGamutMatrix(targetLog: Int): FloatArray {
            val targetM = when (targetLog) {
                1 -> M_XYZ_to_AlexaWideGamut_D65
                2, 3, 4, 8, 9, 10, 11, 12 -> M_XYZ_to_Rec2020_D65
                5, 6 -> M_XYZ_to_SGamut3Cine_D65
                7 -> M_XYZ_to_VGamut_D65
                else -> M_XYZ_to_Rec709_D65
            }
            return multiply3x3ToColMajor(targetM, M_sRGB_D65_to_XYZ)
        }

        /**
         * Builds a column-major 4x4 texture transform mapping GL quad texcoords `(u, v)`
         * (with `v = 1` at screen top) to sensor-space `(tx, ty)` (with `ty = 0` at row 0)
         * rotated clockwise by [sensorOrientationDegrees] so landscape sensor buffers render upright.
         */
        internal fun buildRawTransformMatrix(sensorOrientationDegrees: Int): FloatArray {
            val normalized = ((sensorOrientationDegrees % 360) + 360) % 360
            return when (normalized) {
                90 -> floatArrayOf(
                    0f, -1f, 0f, 0f,
                    -1f, 0f, 0f, 0f,
                    0f, 0f, 1f, 0f,
                    1f, 1f, 0f, 1f
                )
                180 -> floatArrayOf(
                    -1f, 0f, 0f, 0f,
                    0f, 1f, 0f, 0f,
                    0f, 0f, 1f, 0f,
                    1f, 0f, 0f, 1f
                )
                270 -> floatArrayOf(
                    0f, 1f, 0f, 0f,
                    1f, 0f, 0f, 0f,
                    0f, 0f, 1f, 0f,
                    0f, 0f, 0f, 1f
                )
                else -> floatArrayOf(
                    1f, 0f, 0f, 0f,
                    0f, -1f, 0f, 0f,
                    0f, 0f, 1f, 0f,
                    0f, 1f, 0f, 1f
                )
            }
        }

        internal fun computeAspectScale(
            targetWidth: Int,
            targetHeight: Int,
            inputWidth: Int,
            inputHeight: Int,
            transformMatrix: FloatArray
        ): Pair<Float, Float> {
            var scaleX = 1f
            var scaleY = 1f
            if (targetWidth > 0 && targetHeight > 0 && inputWidth > 0 && inputHeight > 0) {
                val rotated = abs(transformMatrix[1]) > abs(transformMatrix[0])
                val inW = if (rotated) inputHeight.toFloat() else inputWidth.toFloat()
                val inH = if (rotated) inputWidth.toFloat() else inputHeight.toFloat()
                val inAspect = inW / inH
                val outAspect = targetWidth.toFloat() / targetHeight.toFloat()
                if (inAspect > outAspect) scaleX = inAspect / outAspect else scaleY = outAspect / inAspect
            }
            return scaleX to scaleY
        }

        internal val VERTEX_SHADER_SRC = """
            #version 300 es
            in vec4 aPosition;
            in vec4 aTexCoord;
            uniform mat4 uTextureMatrix;
            uniform vec2 uScale;
            out vec2 vTexCoord;
            out vec2 vQuadUv;
            void main() {
                gl_Position = vec4(aPosition.x * uScale.x, aPosition.y * uScale.y, 0.0, 1.0);
                vTexCoord = (uTextureMatrix * aTexCoord).xy;
                vQuadUv = aTexCoord.xy;
            }
        """.trimIndent()

        private val COMMON_SHADER_MATH = """
            vec3 srgbToLinear(vec3 c) {
                return mix(c / 12.92, pow((c + vec3(0.055)) / 1.055, vec3(2.4)), step(vec3(0.04045), c));
            }
            float linearToSrgb(float c) {
                return mix(12.92 * max(c, 0.0), 1.055 * pow(max(c, 0.0), 1.0 / 2.4) - 0.055, step(0.0031308, c));
            }
            vec3 linearToSrgb(vec3 c) {
                return mix(12.92 * max(c, vec3(0.0)), 1.055 * pow(max(c, vec3(0.0)), vec3(1.0 / 2.4)) - vec3(0.055), step(vec3(0.0031308), c));
            }
            float log10_f(float x) { return log(max(x, 1e-7)) * 0.4342944819; }

            vec3 applyInverseIspCurve(vec3 c) {
                const float m = 0.22;
                const float invToePower = 0.7518797; // 1.0 / 1.33
                float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
                if (luma <= 1e-5) return vec3(0.0);
                float targetLuma = luma;
                if (luma < m) {
                    float gate = smoothstep(0.0002, 0.0020, luma);
                    float lifted = m * pow(luma / m, invToePower);
                    targetLuma = mix(luma, lifted, gate);
                } else if (luma > 0.50) {
                    float excess = min(luma, 1.0) - 0.50;
                    targetLuma = luma + 0.30 * (excess * excess) / (1.08 - min(luma, 1.0));
                }
                return c * (targetLuma / luma);
            }

            vec3 applyPbrNeutral(vec3 color) {
                const float kBlackOffset = 0.003;
                const float kBlackThreshold = 4.0 * kBlackOffset;
                const float startCompression = 0.8 - kBlackOffset;
                const float desaturation = 0.15;
                float x = min(color.r, min(color.g, color.b));
                color -= (x < kBlackThreshold ? 0.5 * x - 20.8333 * x * x : kBlackOffset);
                float peak = max(color.r, max(color.g, color.b));
                if (peak < startCompression) return max(vec3(0.0), color);
                const float d = 1.0 - startCompression;
                float newPeak = 1.0 - d * d / (peak + d - startCompression);
                color *= newPeak / peak;
                float g = 1.0 - 1.0 / (desaturation * (peak - newPeak) + 1.0);
                return clamp(mix(color, vec3(newPeak), g), 0.0, 1.0);
            }

            vec3 applyNaturalFilmic(vec3 c) {
                mat3 inset = mat3(
                    vec3(0.8566271533, 0.1373189729, 0.1118982130),
                    vec3(0.0951212405, 0.7612419906, 0.0767994186),
                    vec3(0.0482516061, 0.1014390365, 0.8113023684));
                mat3 outset = mat3(
                    vec3(1.1974410769, -0.1964746263, -0.1465574171),
                    vec3(-0.1442615127, 1.3540951315, -0.1082840588),
                    vec3(-0.0531795642, -0.1576205051, 1.2548414759));
                vec3 v = inset * max(c, vec3(0.0));
                vec3 n = v * (2.3134378 * v + 0.8030934);
                vec3 mapped = n / (n + vec3(1.0));
                vec3 outRgb = outset * mapped;
                float peak = max(outRgb.r, max(outRgb.g, outRgb.b));
                if (peak > 1.0) {
                    outRgb *= 1.0 / peak;
                }
                return clamp(outRgb, 0.0, 1.0);
            }

            float uchimuraScalar(float x, float gain) {
                if (x <= 0.0) return 0.0;
                const float P = 1.0, a = 1.25, m = 0.22, l = 0.40, c = 1.33, b = 0.0;
                const float l0 = ((P - m) * l) / a, S0 = m + l0, S1 = m + a * l0;
                float CP = -((a * P) / (P - S1)) / (P * max(1.0, gain * 0.75));
                if (x <= m) return m * pow(x / m, c) + b;
                if (x < m + l0) return m + a * (x - m);
                return P - (P - S1) * exp(CP * (x - S0));
            }

            vec3 applySonyUchimura(vec3 c, float gain) {
                float luma = 0.2126 * c.r + 0.7152 * c.g + 0.0722 * c.b;
                float peak = max(c.r, max(c.g, c.b));
                if (peak <= 0.00001) return vec3(0.0);
                float mappedLuma = uchimuraScalar(luma, gain);
                float mappedPeak = uchimuraScalar(peak, gain);
                float lumaScale = (luma > 1e-5) ? (mappedLuma / luma) : 1.0;
                float peakScale = mappedPeak / peak;
                vec3 outCol = c * min(lumaScale, peakScale);
                float compression = (peak > 0.22) ? max(0.0, peak - mappedPeak) : 0.0;
                float desat = 1.0 - 1.0 / (0.20 * compression + 1.0);
                float outLuma = 0.2126 * outCol.r + 0.7152 * outCol.g + 0.0722 * outCol.b;
                float targetWhite = max(outLuma, mappedPeak);
                return clamp(mix(outCol, vec3(targetWhite), desat), 0.0, 1.0);
            }

            vec3 applyAcesFit(vec3 v) {
                return clamp((v * (2.51 * v + 0.03)) / (v * (2.43 * v + 0.59) + 0.14), 0.0, 1.0);
            }

            const float kColorDensityReduction = 0.0;
            vec3 applySubtractiveDensity(vec3 c, float reduction) {
                float peak = max(c.r, max(c.g, c.b));
                float trough = min(c.r, min(c.g, c.b));
                if (peak <= 1e-4) return c;
                float chroma = (peak - trough) / peak;
                return c * (1.0 - reduction * chroma * chroma);
            }

            float applyLogCurve(float x, int type) {
                if (type != 12) x = max(x, 0.0);
                if (type == 1) return x > 0.010591 ? 0.247190 * log10_f(5.555556 * x + 0.052272) + 0.385537 : 5.367655 * x + 0.092809;
                if (type == 2) return x >= 0.00089 ? 0.344676 * log10_f(0.555556 * x + 0.009468) + 0.790453 : 8.52 * x + 0.0929;
                if (type == 3 || type == 4) return x >= 0.000889 ? 0.245281 * log10_f(5.555556 * x + 0.064829) + 0.384316 : 8.799461 * x + 0.092864;
                if (type == 5 || type == 6) return x >= 0.011250 ? (420.0 + log10_f((x + 0.01) / 0.19) * 261.5) / 1023.0 : (x * 171.2102946929 + 95.0) / 1023.0;
                if (type == 7) return x >= 0.01 ? 0.241514 * log10_f(x + 0.008730) + 0.598206 : 5.6 * x + 0.125;
                if (type == 8) return 0.24136077 * log10_f(max(0.0, x / 0.9) * 87.09937546 + 1.0) + 0.092864125;
                if (type == 9) {
                    float xr = max(0.0, x / 0.9);
                    return xr <= 0.014 ? 1.9754798 * xr + 0.12512219 : 0.36726845 * log10_f(xr * 14.98325 + 1.0) + 0.12240537;
                }
                if (type == 10) return x < 0.328 ? (650.0 * pow(max(0.0, x + 0.0075), 1.0 / 3.0)) / 1023.0 : (150.0 * log(max(x, 1e-7)) + 619.0) / 1023.0;
                if (type == 11) return x <= 0.0078 ? 6.025 * x + 0.0929 : log10_f(x * 0.9892 + 0.0108) * 0.256663 + 0.584555;
                if (type == 12) {
                    const float a = 0.224282, b = 155.975327, c = 0.01;
                    return x >= 0.0 ? a * log10_f(x * b + 1.0) + c : -a * log10_f(-x * b + 1.0) + c;
                }
                return linearToSrgb(x);
            }

            vec3 triangularDither(vec3 color, vec2 coord) {
                vec3 n1 = fract(sin(vec3(dot(coord, vec2(12.9898, 78.233)), dot(coord, vec2(63.7264, 10.873)), dot(coord, vec2(78.2330, 12.989)))) * 43758.5453);
                vec3 n2 = fract(sin(vec3(dot(coord, vec2(93.9898, 67.345)), dot(coord, vec2(41.1234, 39.876)), dot(coord, vec2(27.8192, 84.192)))) * 24634.6345);
                return clamp(color + (n1 - n2) / 255.0, 0.0, 1.0);
            }

            vec3 applyToneAdjustments(
                vec3 color,
                float contrast,
                float saturation,
                float highlights,
                float shadows,
                float whites,
                float blacks
            ) {
                color = max(vec3(0.0), (color - 0.5) * (contrast + 1.0) + 0.5);
                float luma = dot(color, vec3(0.2126, 0.7152, 0.0722));
                color = max(vec3(0.0), vec3(luma) + (color - vec3(luma)) * (saturation + 1.0));
                if (highlights != 0.0 || shadows != 0.0 || whites != 0.0 || blacks != 0.0) {
                    if (highlights != 0.0) {
                        vec3 cv = clamp(color, 0.0, 1.0);
                        color += highlights * (cv * cv) * 0.2;
                    }
                    if (shadows != 0.0) {
                        vec3 sv = 1.0 - clamp(color, 0.0, 1.0);
                        color += shadows * (sv * sv) * 0.2;
                    }
                    if (whites != 0.0) {
                        vec3 wW = clamp((color - 0.5) * 2.0, 0.0, 1.0);
                        color += whites * wW * 0.2;
                    }
                    if (blacks != 0.0) {
                        vec3 wB = clamp((0.5 - color) * 2.0, 0.0, 1.0);
                        color += blacks * wB * 0.2;
                    }
                    color = max(vec3(0.0), color);
                }
                return color;
            }

            float dfPrintHdCurve(float val, float p_s) {
                const float kY0 = 0.461;
                const float s = 0.175;
                const float p_t = 1.65;
                float t = log2(max(val, 1e-6) / 0.18);
                if (t >= 0.0) {
                    float u = (s * t) / (1.0 - kY0);
                    return clamp(kY0 + (1.0 - kY0) * (u / pow(1.0 + pow(u, p_s), 1.0 / p_s)), 0.0, 1.0);
                } else {
                    float u = (s * (-t)) / kY0;
                    return clamp(kY0 - kY0 * (u / pow(1.0 + pow(u, p_t), 1.0 / p_t)), 0.0, 1.0);
                }
            }

            float dfLegacyHdCurve(float val, float s, float p_s, float p_t, float blackCrush) {
                const float kY0 = 0.461;
                float t = log2(max(val, 1e-6) / 0.18);
                float y;
                if (t >= 0.0) {
                    float u = (s * t) / (1.0 - kY0);
                    y = kY0 + (1.0 - kY0) * (u / pow(1.0 + pow(u, p_s), 1.0 / p_s));
                } else {
                    float u = (s * (-t)) / kY0;
                    y = kY0 - kY0 * (u / pow(1.0 + pow(u, p_t), 1.0 / p_t));
                }
                return clamp((y - blackCrush) / (1.0 - blackCrush), 0.0, 1.0);
            }

            vec3 applyDigitalFilmNeutralLutBase(vec3 linearRgb) {
                vec3 c = max(linearRgb, vec3(0.0));
                const float alpha = 0.45 + 0.55 * 0.62;
                mat3 inset = mat3(
                    vec3(0.8566271533, 0.1373189729, 0.1118982130),
                    vec3(0.0951212405, 0.7612419906, 0.0767994186),
                    vec3(0.0482516061, 0.1014390365, 0.8113023684)
                );
                mat3 outset = mat3(
                    vec3(1.1974410769, -0.1964746263, -0.1465574171),
                    vec3(-0.1442615127, 1.3540951315, -0.1082840588),
                    vec3(-0.0531795642, -0.1576205051, 1.2548414759)
                );
                mat3 mIn = mat3(1.0) * (1.0 - alpha) + inset * alpha;
                vec3 v = max(mIn * c, vec3(1e-6));
                const float s = 0.175;
                const float p_s = 2.15 - 0.55 * 0.62;
                const float p_t = 1.45 + 1.05 * 0.15;
                const float blackCrush = 0.0;
                vec3 y = vec3(
                    dfLegacyHdCurve(v.r, s, p_s, p_t, blackCrush),
                    dfLegacyHdCurve(v.g, s, p_s, p_t, blackCrush),
                    dfLegacyHdCurve(v.b, s, p_s, p_t, blackCrush)
                );
                vec3 yLin = srgbToLinear(y);
                const float outAlpha = alpha * 0.90;
                mat3 mOut = mat3(1.0) * (1.0 - outAlpha) + outset * outAlpha;
                vec3 outLin = mOut * yLin;
                float peak = max(outLin.r, max(outLin.g, outLin.b));
                if (peak > 1.0) {
                    outLin *= 1.0 / peak;
                }
                return linearToSrgb(clamp(outLin, 0.0, 1.0));
            }

            vec3 sampleBlueNoiseGrain(vec2 uv, float monoFlag, vec2 fallbackCoord) {
                if (uHasBlueNoise != 0) {
                    vec2 tileUv = uv * vec2(max(uAspectRatio, 0.5), 1.0) * 9.0;
                    float fine = texture(uTexBlueNoise, tileUv).r * 2.0 - 1.0;
                    float clump = texture(uTexBlueNoise, tileUv * 0.45 + vec2(0.17, 0.31)).r * 2.0 - 1.0;
                    float lumaN = 0.65 * fine + 0.35 * clump;
                    if (monoFlag >= 0.5) {
                        return vec3(lumaN);
                    }
                    float cR = texture(uTexBlueNoise, tileUv + vec2(0.29, 0.41)).r * 2.0 - 1.0;
                    float cG = texture(uTexBlueNoise, tileUv + vec2(0.55, 0.15)).r * 2.0 - 1.0;
                    float cB = texture(uTexBlueNoise, tileUv + vec2(0.11, 0.70)).r * 2.0 - 1.0;
                    return vec3(
                        0.78 * lumaN + 0.22 * cR,
                        0.78 * lumaN + 0.22 * cG,
                        0.78 * lumaN + 0.22 * cB
                    );
                }
                float nf = fract(sin(dot(floor(fallbackCoord * 0.5), vec2(127.1, 311.7))) * 43758.5453) * 2.0 - 1.0;
                return vec3(nf);
            }

            vec3 applyDigitalFilmCoreFromRec709(
                vec3 linearRec709,
                mat3 sensMat, mat3 dirMat, mat3 dyeCrossMat, mat3 printMat,
                vec4 dMin, vec4 dMax, vec4 kHd, vec4 e0, vec4 nu,
                vec4 evShift, vec4 dMask, vec4 baseAnchor, vec4 midRef, vec4 negAnchor,
                vec3 printerLights, vec3 shadowTint, vec3 highlightTint,
                vec2 grainUv, vec2 fallbackCoord, int applyGrain
            ) {
                mat3 m709To2020 = mat3(
                    vec3(0.6274039, 0.0690973, 0.0163914),
                    vec3(0.3292830, 0.9195404, 0.0880133),
                    vec3(0.0433131, 0.0113623, 0.8955953)
                );
                vec3 linearRec2020 = max(m709To2020 * max(linearRec709, vec3(0.0)), vec3(0.0));
                vec3 eLin = max(sensMat * linearRec2020, vec3(1e-6));
                vec3 eLog = vec3(log(eLin.r / 0.18), log(eLin.g / 0.18), log(eLin.b / 0.18)) * 0.4342944819 + evShift.xyz;
                vec3 arg = clamp(kHd.xyz * (eLog - e0.xyz), vec3(-40.0), vec3(40.0));
                vec3 denom = pow(vec3(1.0) + nu.xyz * exp(-arg), vec3(1.0) / nu.xyz);
                vec3 dRaw = dMin.xyz + (dMax.xyz - dMin.xyz) / denom;

                vec3 delta0 = max(dRaw - dMin.xyz, vec3(0.0));
                vec3 deltaDir = max(dirMat * delta0, vec3(0.0));
                if (applyGrain != 0 && baseAnchor.w > 0.0) {
                    float normD = clamp((deltaDir.r + deltaDir.g + deltaDir.b) / (3.0 * 1.6), 0.0, 1.0);
                    float shadowEnv = 1.0 + 0.55 * (1.0 - smoothstep(0.05, 0.55, normD));
                    float hiRoll = 1.0 - 0.55 * smoothstep(0.65, 1.0, normD);
                    float amp = 0.034 * baseAnchor.w * shadowEnv * hiRoll;
                    vec3 bn = sampleBlueNoiseGrain(grainUv, evShift.w, fallbackCoord);
                    deltaDir = max(deltaDir + bn * amp, vec3(0.0));
                }
                vec3 uMask = clamp(deltaDir / (dMax.xyz - dMin.xyz), vec3(0.0), vec3(1.0));
                vec3 dNeg = dMin.xyz + deltaDir + dMask.xyz * (vec3(1.0) - dMin.w * uMask);
                vec3 dSeen = dyeCrossMat * dNeg;

                bool isNegativeView = dMask.w >= 0.5 && dMask.w < 1.5;
                if (isNegativeView) {
                    vec3 expArg = clamp(-(dSeen - negAnchor.xyz), vec3(-4.0), vec3(1.0));
                    vec3 tView = clamp(exp(expArg * 2.302585093), vec3(0.0), vec3(1.0));
                    return linearToSrgb(tView);
                }

                vec3 dRel = (dSeen - baseAnchor.xyz) - (midRef.xyz - baseAnchor.xyz) + printerLights + vec3(nu.w);
                vec3 ePrint = 0.18 * exp(clamp(dMax.w * dRel, vec3(-3.5), vec3(3.5)) * 2.302585093);

                bool isMono = evShift.w >= 0.5;
                vec3 rgb709;
                if (!isMono) {
                    vec3 print2020 = max(printMat * ePrint, vec3(0.0));
                    mat3 m2020To709 = mat3(
                        vec3( 1.6604910, -0.1245505, -0.0181508),
                        vec3(-0.5876411,  1.1328999, -0.1005789),
                        vec3(-0.0728499, -0.0083494,  1.1187297)
                    );
                    rgb709 = max(m2020To709 * print2020, vec3(0.0));
                } else {
                    rgb709 = ePrint;
                }

                float shoulderSoft = e0.w;
                float alpha = 0.40 + 0.45 * shoulderSoft;
                mat3 inset = mat3(
                    vec3(0.8566271533, 0.1373189729, 0.1118982130),
                    vec3(0.0951212405, 0.7612419906, 0.0767994186),
                    vec3(0.0482516061, 0.1014390365, 0.8113023684)
                );
                mat3 outset = mat3(
                    vec3(1.1974410769, -0.1964746263, -0.1465574171),
                    vec3(-0.1442615127, 1.3540951315, -0.1082840588),
                    vec3(-0.0531795642, -0.1576205051, 1.2548414759)
                );
                mat3 mIn = mat3(1.0) * (1.0 - alpha) + inset * alpha;
                vec3 v = max(mIn * rgb709, vec3(1e-6));
                float p_s = 2.05 - 0.45 * shoulderSoft;
                vec3 y = vec3(dfPrintHdCurve(v.r, p_s), dfPrintHdCurve(v.g, p_s), dfPrintHdCurve(v.b, p_s));
                vec3 yLin = srgbToLinear(y);
                float outAlpha = alpha * 0.90;
                mat3 mOut = mat3(1.0) * (1.0 - outAlpha) + outset * outAlpha;
                vec3 outLin = mOut * yLin;
                float peak = max(outLin.r, max(outLin.g, outLin.b));
                if (peak > 1.0) {
                    outLin *= 1.0 / peak;
                }
                vec3 outSrgb = linearToSrgb(clamp(outLin, 0.0, 1.0));
                if (!isMono) {
                    float luma = dot(outSrgb, vec3(0.2126, 0.7152, 0.0722));
                    float wSh = 4.0 * (1.0 - luma) * (1.0 - luma) * luma;
                    float wHi = 4.0 * luma * luma * (1.0 - luma);
                    outSrgb = clamp(outSrgb + wSh * shadowTint + wHi * highlightTint, 0.0, 1.0);
                }
                float blackLift = kHd.w;
                if (blackLift > 0.0) {
                    outSrgb = clamp(vec3(blackLift) + (1.0 - blackLift) * outSrgb, 0.0, 1.0);
                }
                return outSrgb;
            }

            vec3 applyDigitalFilmPreviewGrain(vec3 srgb, vec2 grainUv, vec2 fallbackCoord, float grain, float monoFlag) {
                if (grain <= 0.0) return srgb;
                float luma = dot(srgb, vec3(0.2126, 0.7152, 0.0722));
                float env = pow(clamp(4.0 * luma * (1.0 - luma), 0.0, 1.0), 0.75);
                float amp = 0.028 * grain * env;
                vec3 bn = sampleBlueNoiseGrain(grainUv, monoFlag, fallbackCoord);
                return clamp(srgb + bn * amp, 0.0, 1.0);
            }
        """.trimIndent()

        internal val PREVIEW_FRAGMENT_SHADER_SRC = """
            #version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
            precision highp float;
            precision highp sampler3D;

            uniform samplerExternalOES uTexture;
            uniform sampler3D uLut;
            uniform mat3 uGamutMatrix;
            uniform int uLogType;
            uniform int uLutSize;
            uniform int uColorEngineMode;
            uniform int uFocusPeakingEnabled;
            uniform vec2 uTexelSize;
            uniform float uPreviewGain;
            uniform mat3 uWbPreviewMatrix;
            uniform int uPreviewInputDomain;
            uniform float uExposure;
            uniform float uContrast;
            uniform float uSaturation;
            uniform float uHighlights;
            uniform float uShadows;
            uniform float uWhites;
            uniform float uBlacks;
            uniform mat3 uDfSensMat;
            uniform mat3 uDfDirMat;
            uniform mat3 uDfDyeCrossMat;
            uniform mat3 uDfPrintMat;
            uniform vec4 uDfDMin;
            uniform vec4 uDfDMax;
            uniform vec4 uDfKHd;
            uniform vec4 uDfE0;
            uniform vec4 uDfNu;
            uniform vec4 uDfEvShift;
            uniform vec4 uDfDMask;
            uniform vec4 uDfBaseAnchor;
            uniform vec4 uDfMidRef;
            uniform vec4 uDfNegAnchor;
            uniform vec3 uDfPrinterLights;
            uniform vec3 uDfShadowTint;
            uniform vec3 uDfHighlightTint;
            uniform vec4 uDfLensOptics;
            uniform highp sampler2D uTexBlueNoise;
            uniform int uHasBlueNoise;
            uniform float uAspectRatio;
            uniform highp sampler2D uTexOpticalGlow;
            uniform int uHasOpticalGlow;
            uniform int uApplyOpticalGrain;

            in vec2 vTexCoord;
            in vec2 vQuadUv;
            out vec4 outColor;

            $COMMON_SHADER_MATH

            void main() {
                vec2 optD = vQuadUv - vec2(0.5);
                float optR2 = dot(optD, optD) * 4.0;
                vec4 src;
                if (uDfLensOptics.x > 0.0 && optR2 > 0.001) {
                    vec2 caShift = (vTexCoord - vec2(0.5)) * (uDfLensOptics.x * 0.0045 * optR2);
                    float srcR = texture(uTexture, clamp(vTexCoord - caShift, vec2(0.0), vec2(1.0))).r;
                    float srcG = texture(uTexture, vTexCoord).g;
                    float srcB = texture(uTexture, clamp(vTexCoord + caShift, vec2(0.0), vec2(1.0))).b;
                    src = vec4(srcR, srcG, srcB, 1.0);
                } else {
                    src = texture(uTexture, vTexCoord);
                }
                if (uDfLensOptics.y > 0.0) {
                    float softW = smoothstep(0.45, 1.35, sqrt(optR2)) * uDfLensOptics.y * 0.45;
                    if (softW > 0.001) {
                        vec2 stepUv = uTexelSize * 1.25;
                        vec3 blurSum = texture(uTexture, clamp(vTexCoord + vec2( stepUv.x,  stepUv.y), vec2(0.0), vec2(1.0))).rgb
                            + texture(uTexture, clamp(vTexCoord + vec2(-stepUv.x,  stepUv.y), vec2(0.0), vec2(1.0))).rgb
                            + texture(uTexture, clamp(vTexCoord + vec2( stepUv.x, -stepUv.y), vec2(0.0), vec2(1.0))).rgb
                            + texture(uTexture, clamp(vTexCoord + vec2(-stepUv.x, -stepUv.y), vec2(0.0), vec2(1.0))).rgb;
                        src.rgb = mix(src.rgb, blurSum * 0.25, softW);
                    }
                }
                vec3 srcLinear;
                if (uPreviewInputDomain == 2) {
                    srcLinear = pow(max(src.rgb, vec3(0.0)), vec3(2.2));
                } else if (uPreviewInputDomain == 1) {
                    srcLinear = applyInverseIspCurve(srgbToLinear(src.rgb));
                } else {
                    srcLinear = srgbToLinear(src.rgb);
                }
                srcLinear *= uPreviewGain * exp2(uExposure);
                vec3 linearRgb = max(vec3(0.0), uWbPreviewMatrix * srcLinear);
                if (uDfLensOptics.z > 0.0) {
                    float vig = pow(max(1.0 - uDfLensOptics.z * 0.22 * min(optR2, 1.6), 0.35), 2.0);
                    linearRgb *= vig;
                }
                if (uHasOpticalGlow != 0) {
                    linearRgb += texture(uTexOpticalGlow, vQuadUv).rgb;
                }

                vec3 finalRgb;
                if (uLutSize > 0) {
                    vec3 baseRgb;
                    if (uLogType == 0 && (uColorEngineMode == 4 || uColorEngineMode == 5)) {
                        baseRgb = applyDigitalFilmNeutralLutBase(linearRgb);
                    } else {
                        vec3 wideGamutRgb = max(vec3(0.0), uGamutMatrix * linearRgb);
                        baseRgb = vec3(applyLogCurve(wideGamutRgb.r, uLogType), applyLogCurve(wideGamutRgb.g, uLogType), applyLogCurve(wideGamutRgb.b, uLogType));
                    }
                    vec3 adjusted = clamp(applyToneAdjustments(baseRgb, uContrast, uSaturation, uHighlights, uShadows, uWhites, uBlacks), 0.0, 1.0);
                    float lutSizeFloat = float(uLutSize);
                    vec3 lutCoord = adjusted * ((lutSizeFloat - 1.0) / lutSizeFloat) + vec3(0.5 / lutSizeFloat);
                    vec3 graded = texture(uLut, lutCoord).rgb;
                    if (uApplyOpticalGrain != 0) {
                        graded = applyDigitalFilmPreviewGrain(graded, vQuadUv, gl_FragCoord.xy, uDfBaseAnchor.w, 0.0);
                    }
                    finalRgb = triangularDither(graded, gl_FragCoord.xy);
                } else if (uLogType > 0) {
                    vec3 wideGamutRgb = max(vec3(0.0), uGamutMatrix * linearRgb);
                    vec3 logRgb = vec3(applyLogCurve(wideGamutRgb.r, uLogType), applyLogCurve(wideGamutRgb.g, uLogType), applyLogCurve(wideGamutRgb.b, uLogType));
                    vec3 adjusted = applyToneAdjustments(logRgb, uContrast, uSaturation, uHighlights, uShadows, uWhites, uBlacks);
                    finalRgb = triangularDither(adjusted, gl_FragCoord.xy);
                } else if (uColorEngineMode == 4 || uColorEngineMode == 5) {
                    vec3 srgb = applyToneAdjustments(
                        applyDigitalFilmCoreFromRec709(
                            linearRgb,
                            uDfSensMat, uDfDirMat, uDfDyeCrossMat, uDfPrintMat,
                            uDfDMin, uDfDMax, uDfKHd, uDfE0, uDfNu,
                            uDfEvShift, uDfDMask, uDfBaseAnchor, uDfMidRef, uDfNegAnchor,
                            uDfPrinterLights, uDfShadowTint, uDfHighlightTint,
                            vQuadUv, gl_FragCoord.xy, uApplyOpticalGrain
                        ),
                        uContrast, uSaturation, uHighlights, uShadows, uWhites, uBlacks
                    );
                    finalRgb = triangularDither(srgb, gl_FragCoord.xy);
                } else {
                    vec3 mapped = uColorEngineMode == 0 ? applyPbrNeutral(linearRgb)
                        : (uColorEngineMode == 1 ? applyNaturalFilmic(linearRgb)
                        : (uColorEngineMode == 2 ? applySonyUchimura(linearRgb, uPreviewGain) : applyAcesFit(linearRgb)));
                    if (uColorEngineMode == 2 && kColorDensityReduction > 0.0) {
                        mapped = applySubtractiveDensity(mapped, kColorDensityReduction);
                    }
                    vec3 srgb = applyToneAdjustments(linearToSrgb(mapped), uContrast, uSaturation, uHighlights, uShadows, uWhites, uBlacks);
                    finalRgb = triangularDither(srgb, gl_FragCoord.xy);
                }
                if (uFocusPeakingEnabled == 1) {
                    float lumN = dot(texture(uTexture, vTexCoord + vec2(0.0, uTexelSize.y)).rgb, vec3(0.299, 0.587, 0.114));
                    float lumS = dot(texture(uTexture, vTexCoord - vec2(0.0, uTexelSize.y)).rgb, vec3(0.299, 0.587, 0.114));
                    float lumE = dot(texture(uTexture, vTexCoord + vec2(uTexelSize.x, 0.0)).rgb, vec3(0.299, 0.587, 0.114));
                    float lumW = dot(texture(uTexture, vTexCoord - vec2(uTexelSize.x, 0.0)).rgb, vec3(0.299, 0.587, 0.114));
                    if (abs(lumN - lumS) + abs(lumE - lumW) > 0.16) {
                        finalRgb = mix(finalRgb, vec3(0.0, 1.0, 0.3), 0.85);
                    }
                }
                outColor = vec4(finalRgb, 1.0);
            }
        """.trimIndent()

        internal val FRAGMENT_SHADER_SRC = PREVIEW_FRAGMENT_SHADER_SRC

        internal val RAW_FRAGMENT_SHADER_SRC = """
            #version 300 es
            precision highp float;
            precision highp sampler2D;
            precision highp usampler2D;
            precision highp sampler3D;

            uniform highp usampler2D uRawBayerTexture;
            uniform sampler3D uLut;
            uniform highp sampler2D uTexLsc;
            uniform int uHasLsc;
            uniform ivec2 uRawImageSize;
            uniform int uRawCfaPattern;
            uniform vec4 uRawBlackLevel;
            uniform float uRawWhiteLevel;
            uniform vec3 uRawWbGains;
            uniform mat3 uRawCcm;
            uniform mat3 uGamutMatrix;
            uniform int uLogType;
            uniform int uLutSize;
            uniform int uColorEngineMode;
            uniform float uPreviewGain;
            uniform float uExposure;
            uniform float uContrast;
            uniform float uSaturation;
            uniform float uHighlights;
            uniform float uShadows;
            uniform float uWhites;
            uniform float uBlacks;
            uniform mat3 uDfSensMat;
            uniform mat3 uDfDirMat;
            uniform mat3 uDfDyeCrossMat;
            uniform mat3 uDfPrintMat;
            uniform vec4 uDfDMin;
            uniform vec4 uDfDMax;
            uniform vec4 uDfKHd;
            uniform vec4 uDfE0;
            uniform vec4 uDfNu;
            uniform vec4 uDfEvShift;
            uniform vec4 uDfDMask;
            uniform vec4 uDfBaseAnchor;
            uniform vec4 uDfMidRef;
            uniform vec4 uDfNegAnchor;
            uniform vec3 uDfPrinterLights;
            uniform vec3 uDfShadowTint;
            uniform vec3 uDfHighlightTint;
            uniform vec4 uDfLensOptics;
            uniform highp sampler2D uTexBlueNoise;
            uniform int uHasBlueNoise;
            uniform float uAspectRatio;
            uniform highp sampler2D uTexOpticalGlow;
            uniform int uHasOpticalGlow;
            uniform int uApplyOpticalGrain;

            in vec2 vTexCoord;
            in vec2 vQuadUv;
            out vec4 outColor;

            $COMMON_SHADER_MATH

            float fetchBayerNorm(ivec2 pos, float bl) {
                uint v = texelFetch(uRawBayerTexture, pos, 0).r;
                return clamp((float(v) - bl) / max(1.0, uRawWhiteLevel - bl), 0.0, 1.0);
            }

            void main() {
                ivec2 p = clamp(ivec2(vTexCoord * vec2(uRawImageSize)), ivec2(0), uRawImageSize - 1);
                int xL = (p.x > 0) ? (p.x - 1) : min(1, uRawImageSize.x - 1);
                int xR = (p.x + 1 < uRawImageSize.x) ? (p.x + 1) : max(0, uRawImageSize.x - 2);
                int yT = (p.y > 0) ? (p.y - 1) : min(1, uRawImageSize.y - 1);
                int yB = (p.y + 1 < uRawImageSize.y) ? (p.y + 1) : max(0, uRawImageSize.y - 2);

                float blR = uRawBlackLevel.r, blGr = uRawBlackLevel.g, blGb = uRawBlackLevel.b, blB = uRawBlackLevel.a;

                int sx = (uRawCfaPattern == 1 || uRawCfaPattern == 3) ? (1 - (p.x & 1)) : (p.x & 1);
                int sy = (uRawCfaPattern == 2 || uRawCfaPattern == 3) ? (1 - (p.y & 1)) : (p.y & 1);
                int site = (sy << 1) | sx;

                float r = 0.0, g = 0.0, b = 0.0;
                if (site == 0) { // R
                    r = fetchBayerNorm(p, blR);
                    g = 0.25 * (
                        fetchBayerNorm(ivec2(xL, p.y), blGr) +
                        fetchBayerNorm(ivec2(xR, p.y), blGr) +
                        fetchBayerNorm(ivec2(p.x, yT), blGb) +
                        fetchBayerNorm(ivec2(p.x, yB), blGb)
                    );
                    b = 0.25 * (
                        fetchBayerNorm(ivec2(xL, yT), blB) +
                        fetchBayerNorm(ivec2(xR, yT), blB) +
                        fetchBayerNorm(ivec2(xL, yB), blB) +
                        fetchBayerNorm(ivec2(xR, yB), blB)
                    );
                } else if (site == 1) { // Gr
                    g = fetchBayerNorm(p, blGr);
                    r = 0.5 * (fetchBayerNorm(ivec2(xL, p.y), blR) + fetchBayerNorm(ivec2(xR, p.y), blR));
                    b = 0.5 * (fetchBayerNorm(ivec2(p.x, yT), blB) + fetchBayerNorm(ivec2(p.x, yB), blB));
                } else if (site == 2) { // Gb
                    g = fetchBayerNorm(p, blGb);
                    b = 0.5 * (fetchBayerNorm(ivec2(xL, p.y), blB) + fetchBayerNorm(ivec2(xR, p.y), blB));
                    r = 0.5 * (fetchBayerNorm(ivec2(p.x, yT), blR) + fetchBayerNorm(ivec2(p.x, yB), blR));
                } else { // 3: B
                    b = fetchBayerNorm(p, blB);
                    g = 0.25 * (
                        fetchBayerNorm(ivec2(xL, p.y), blGb) +
                        fetchBayerNorm(ivec2(xR, p.y), blGb) +
                        fetchBayerNorm(ivec2(p.x, yT), blGr) +
                        fetchBayerNorm(ivec2(p.x, yB), blGr)
                    );
                    r = 0.25 * (
                        fetchBayerNorm(ivec2(xL, yT), blR) +
                        fetchBayerNorm(ivec2(xR, yT), blR) +
                        fetchBayerNorm(ivec2(xL, yB), blR) +
                        fetchBayerNorm(ivec2(xR, yB), blR)
                    );
                }

                float maxRaw = max(r, max(g, b));

                if (uHasLsc != 0) {
                    vec4 lscGain = texture(uTexLsc, vTexCoord);
                    r *= lscGain.r;
                    g *= lscGain.g;
                    b *= lscGain.b;
                }

                vec3 wbColor = vec3(r, g, b) * uRawWbGains * (uPreviewGain * exp2(uExposure));
                vec3 sensorLinear = max(vec3(0.0), uRawCcm * wbColor);

                if (maxRaw > 0.95) {
                    float t = clamp((maxRaw - 0.95) / (1.0 - 0.95), 0.0, 1.0);
                    float blendFactor = t * t * (3.0 - 2.0 * t);
                    float peakLuma = max(sensorLinear.r, max(sensorLinear.g, sensorLinear.b));
                    sensorLinear = mix(sensorLinear, vec3(peakLuma), blendFactor);
                }
                vec3 linearRgb = sensorLinear;
                if (uDfLensOptics.z > 0.0) {
                    vec2 optD = vQuadUv - vec2(0.5);
                    float optR2 = dot(optD, optD) * 4.0;
                    float vig = pow(max(1.0 - uDfLensOptics.z * 0.22 * min(optR2, 1.6), 0.35), 2.0);
                    linearRgb *= vig;
                }

                vec3 finalRgb;
                if (uLutSize > 0) {
                    vec3 baseRgb;
                    if (uLogType == 0 && (uColorEngineMode == 4 || uColorEngineMode == 5)) {
                        baseRgb = applyDigitalFilmNeutralLutBase(linearRgb);
                    } else {
                        vec3 wideGamutRgb = max(vec3(0.0), uGamutMatrix * linearRgb);
                        baseRgb = vec3(applyLogCurve(wideGamutRgb.r, uLogType), applyLogCurve(wideGamutRgb.g, uLogType), applyLogCurve(wideGamutRgb.b, uLogType));
                    }
                    vec3 adjusted = clamp(applyToneAdjustments(baseRgb, uContrast, uSaturation, uHighlights, uShadows, uWhites, uBlacks), 0.0, 1.0);
                    float lutSizeFloat = float(uLutSize);
                    vec3 lutCoord = adjusted * ((lutSizeFloat - 1.0) / lutSizeFloat) + vec3(0.5 / lutSizeFloat);
                    vec3 graded = texture(uLut, lutCoord).rgb;
                    if (uApplyOpticalGrain != 0) {
                        graded = applyDigitalFilmPreviewGrain(graded, vQuadUv, gl_FragCoord.xy, uDfBaseAnchor.w, 0.0);
                    }
                    finalRgb = triangularDither(graded, gl_FragCoord.xy);
                } else if (uLogType > 0) {
                    vec3 wideGamutRgb = max(vec3(0.0), uGamutMatrix * linearRgb);
                    vec3 logRgb = vec3(applyLogCurve(wideGamutRgb.r, uLogType), applyLogCurve(wideGamutRgb.g, uLogType), applyLogCurve(wideGamutRgb.b, uLogType));
                    vec3 adjusted = applyToneAdjustments(logRgb, uContrast, uSaturation, uHighlights, uShadows, uWhites, uBlacks);
                    finalRgb = triangularDither(adjusted, gl_FragCoord.xy);
                } else if (uColorEngineMode == 4 || uColorEngineMode == 5) {
                    vec3 srgb = applyToneAdjustments(
                        applyDigitalFilmCoreFromRec709(
                            linearRgb,
                            uDfSensMat, uDfDirMat, uDfDyeCrossMat, uDfPrintMat,
                            uDfDMin, uDfDMax, uDfKHd, uDfE0, uDfNu,
                            uDfEvShift, uDfDMask, uDfBaseAnchor, uDfMidRef, uDfNegAnchor,
                            uDfPrinterLights, uDfShadowTint, uDfHighlightTint,
                            vQuadUv, gl_FragCoord.xy, uApplyOpticalGrain
                        ),
                        uContrast, uSaturation, uHighlights, uShadows, uWhites, uBlacks
                    );
                    finalRgb = triangularDither(srgb, gl_FragCoord.xy);
                } else {
                    vec3 mapped = uColorEngineMode == 0 ? applyPbrNeutral(linearRgb)
                        : (uColorEngineMode == 1 ? applyNaturalFilmic(linearRgb)
                        : (uColorEngineMode == 2 ? applySonyUchimura(linearRgb, uPreviewGain) : applyAcesFit(linearRgb)));
                    if (uColorEngineMode == 2 && kColorDensityReduction > 0.0) {
                        mapped = applySubtractiveDensity(mapped, kColorDensityReduction);
                    }
                    vec3 srgb = applyToneAdjustments(linearToSrgb(mapped), uContrast, uSaturation, uHighlights, uShadows, uWhites, uBlacks);
                    finalRgb = triangularDither(srgb, gl_FragCoord.xy);
                }
                outColor = vec4(finalRgb, 1.0);
            }
        """.trimIndent()

        internal val VF_QUAD_VERTEX_SHADER_SRC = """
            #version 300 es
            in vec4 aPosition;
            in vec4 aTexCoord;
            out vec2 vTexCoord;
            void main() {
                gl_Position = vec4(aPosition.xy, 0.0, 1.0);
                vTexCoord = aTexCoord.xy;
            }
        """.trimIndent()

        internal val VF_GLOW_EXTRACT_FRAGMENT_SHADER_SRC = """
            #version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
            precision highp float;
            uniform samplerExternalOES uTexture;
            uniform mat4 uTextureMatrix;
            uniform mat3 uWbPreviewMatrix;
            uniform int uPreviewInputDomain;
            uniform float uPreviewGain;
            uniform float uExposure;
            uniform vec4 uDfOptics;
            in vec2 vTexCoord;
            out vec4 outColor;

            vec3 srgbToLinear(vec3 c) {
                return mix(c / 12.92, pow((c + vec3(0.055)) / 1.055, vec3(2.4)), step(vec3(0.04045), c));
            }
            vec3 applyInverseIspCurve(vec3 c) {
                const float m = 0.22;
                const float invToePower = 0.7518797;
                float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
                if (luma <= 1e-5) return vec3(0.0);
                float targetLuma = luma;
                if (luma < m) {
                    float gate = smoothstep(0.0002, 0.0020, luma);
                    float lifted = m * pow(luma / m, invToePower);
                    targetLuma = mix(luma, lifted, gate);
                } else if (luma > 0.50) {
                    float excess = min(luma, 1.0) - 0.50;
                    targetLuma = luma + 0.30 * (excess * excess) / (1.08 - min(luma, 1.0));
                }
                return c * (targetLuma / luma);
            }
            void main() {
                vec2 oesUv = (uTextureMatrix * vec4(vTexCoord, 0.0, 1.0)).xy;
                vec3 src = texture(uTexture, oesUv).rgb;
                vec3 srcLinear;
                if (uPreviewInputDomain == 2) {
                    srcLinear = pow(max(src, vec3(0.0)), vec3(2.2));
                } else if (uPreviewInputDomain == 1) {
                    srcLinear = applyInverseIspCurve(srgbToLinear(src));
                } else {
                    srcLinear = srgbToLinear(src);
                }
                srcLinear *= uPreviewGain * exp2(uExposure);
                vec3 linearRgb = max(vec3(0.0), uWbPreviewMatrix * srcLinear);
                float glow = uDfOptics.y;
                float halation = uDfOptics.z;
                vec3 outRadiance = vec3(0.0);
                if (glow > 0.0) {
                    float tGlow = 0.85 - 0.30 * glow;
                    vec3 exG = max(linearRgb - vec3(tGlow), vec3(0.0));
                    vec3 hlG = (exG * exG) / (exG + vec3(0.35));
                    outRadiance += (0.18 * glow) * hlG * vec3(1.0, 0.96, 0.90);
                }
                if (halation > 0.0) {
                    vec3 exH = max(linearRgb - vec3(0.65), vec3(0.0));
                    vec3 hlH = (exH * exH) / (exH + vec3(0.25));
                    outRadiance += (0.42 * halation) * hlH * vec3(1.0, 0.20, 0.02);
                }
                outColor = vec4(outRadiance, 1.0);
            }
        """.trimIndent()

        internal val VF_GLOW_BLUR_FRAGMENT_SHADER_SRC = """
            #version 300 es
            precision highp float;
            uniform sampler2D uTexSrc;
            uniform vec2 uTexelStep;
            in vec2 vTexCoord;
            out vec4 outColor;
            void main() {
                vec3 sum = texture(uTexSrc, vTexCoord).rgb * 0.227027;
                sum += texture(uTexSrc, vTexCoord + uTexelStep * 1.384615).rgb * 0.316216;
                sum += texture(uTexSrc, vTexCoord - uTexelStep * 1.384615).rgb * 0.316216;
                sum += texture(uTexSrc, vTexCoord + uTexelStep * 3.230769).rgb * 0.070270;
                sum += texture(uTexSrc, vTexCoord - uTexelStep * 3.230769).rgb * 0.070270;
                outColor = vec4(sum, 1.0);
            }
        """.trimIndent()
    }
}
