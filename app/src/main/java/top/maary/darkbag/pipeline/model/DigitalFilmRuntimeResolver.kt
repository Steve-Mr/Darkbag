package top.maary.darkbag.pipeline.model

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Precomputed per-frame runtime parameters mirroring C++ DigitalFilmEngine::resolveDigitalFilmRuntime.
 * Matrices are stored column-major for direct GLES glUniformMatrix3fv(..., transpose = false) upload.
 */
data class ResolvedDigitalFilmRuntime(
    val mSensColMajor: FloatArray,
    val mDirColMajor: FloatArray,
    val dyeCrossColMajor: FloatArray,
    val mPrintColMajor: FloatArray,
    val dMin: FloatArray,
    val dMax: FloatArray,
    val kHd: FloatArray,
    val e0: FloatArray,
    val nu: FloatArray,
    val evShiftEff: FloatArray,
    val dMask: FloatArray,
    val maskConsume: Float,
    val dSeenBase: FloatArray,
    val dSeenMid18: FloatArray,
    val dAnchorNeg: FloatArray,
    val gammaPrintEff: Float,
    val printerLights: FloatArray,
    val densityOffset: Float,
    val blackLift: Float,
    val shoulderSoftness: Float,
    val shadowTint: FloatArray,
    val highlightTint: FloatArray,
    val mono: Boolean,
    val viewMode: Int,
    val grainEff: Float,
    val glow: Float,
    val halation: Float,
    val caStrength: Float = 0.0f,
    val edgeSoftness: Float = 0.0f,
    val vignette: Float = 0.0f,
    val autoMetering: Boolean = true
)

data class AutoMeterAdjustment(
    val densityOffset: Float = 0.0f,
    val balanceR: Float = 0.0f,
    val balanceG: Float = 0.0f,
    val balanceB: Float = 0.0f
)

object DigitalFilmRuntimeResolver {

    private const val LOG10_2 = 0.3010299957f
    private const val LN_10 = 2.302585093f

    private fun toColMajor(rowMajor: FloatArray): FloatArray = floatArrayOf(
        rowMajor[0], rowMajor[3], rowMajor[6],
        rowMajor[1], rowMajor[4], rowMajor[7],
        rowMajor[2], rowMajor[5], rowMajor[8]
    )

    private fun mulRowMajor(m: FloatArray, v: FloatArray): FloatArray = floatArrayOf(
        m[0] * v[0] + m[1] * v[1] + m[2] * v[2],
        m[3] * v[0] + m[4] * v[1] + m[5] * v[2],
        m[6] * v[0] + m[7] * v[1] + m[8] * v[2]
    )

    private fun evalStockNoiseless(
        eLin: FloatArray,
        stock: DigitalEmulsionItem,
        kHd: FloatArray,
        evShift: FloatArray
    ): FloatArray {
        val dRaw = FloatArray(3)
        for (c in 0 until 3) {
            val eLog = log10(max(eLin[c], 1e-6f) / 0.18f) + evShift[c]
            val arg = (kHd[c] * (eLog - stock.e0[c])).coerceIn(-40.0f, 40.0f)
            val denom = (1.0f + stock.nu[c] * exp(-arg)).pow(1.0f / stock.nu[c])
            dRaw[c] = stock.dMin[c] + (stock.dMax[c] - stock.dMin[c]) / denom
        }
        val delta0 = floatArrayOf(
            max(dRaw[0] - stock.dMin[0], 0.0f),
            max(dRaw[1] - stock.dMin[1], 0.0f),
            max(dRaw[2] - stock.dMin[2], 0.0f)
        )
        val deltaDir = mulRowMajor(stock.mDirRowMajor, delta0)
        val dNeg = FloatArray(3)
        for (c in 0 until 3) {
            val d = max(deltaDir[c], 0.0f)
            val u = (d / (stock.dMax[c] - stock.dMin[c])).coerceIn(0.0f, 1.0f)
            dNeg[c] = stock.dMin[c] + d + stock.dMask[c] * (1.0f - stock.maskConsume * u)
        }
        return mulRowMajor(stock.dyeCrossRowMajor, dNeg)
    }

    fun resolve(
        recipe: DigitalFilmRecipe,
        viewMode: DigitalFilmViewMode = DigitalFilmViewMode.POSITIVE
    ): ResolvedDigitalFilmRuntime {
        val c = recipe.clamped()
        val stock = DigitalEmulsionCatalog.findById(c.emulsionId)
        val print = DigitalPrintCatalog.findById(c.printStyleId)

        val ratingTotalEv = stock.baseRatingEv + c.emulsionOverrides.exposureRatingEv
        val push = c.emulsionOverrides.developmentPush
        val evShiftEff = FloatArray(3) { i -> stock.evShift[i] + ratingTotalEv * LOG10_2 }
        val kHd = FloatArray(3) { i ->
            val gammaEff = stock.gamma[i] * (1.0f + 0.12f * push)
            val span = stock.dMax[i] - stock.dMin[i]
            val factor = (1.0f + stock.nu[i]).pow(-1.0f / stock.nu[i] - 1.0f)
            gammaEff / (span * factor)
        }

        val dSeenBase = evalStockNoiseless(floatArrayOf(1e-6f, 1e-6f, 1e-6f), stock, kHd, evShiftEff)
        val dSeenMid18 = evalStockNoiseless(
            floatArrayOf(0.18f, 0.18f, 0.18f),
            stock,
            kHd,
            floatArrayOf(0.0f, 0.0f, 0.0f)
        )

        val targetBaseLin = if (stock.mono) {
            floatArrayOf(0.74f, 0.74f, 0.74f)
        } else {
            floatArrayOf(0.506f, 0.095f, 0.0196f)
        }
        val dAnchorNeg = FloatArray(3) { i -> dSeenBase[i] + log10(targetBaseLin[i]) }

        val gammaPrintEff = (print.gammaPrint * (1.0f + c.printAdjustments.contrastOffset)).coerceIn(1.10f, 2.60f)
        val printerLights = if (stock.mono) {
            floatArrayOf(0.0f, 0.0f, 0.0f)
        } else {
            floatArrayOf(
                print.defaultPrinterLights[0] + c.printAdjustments.printerLightR,
                print.defaultPrinterLights[1] + c.printAdjustments.printerLightG,
                print.defaultPrinterLights[2] + c.printAdjustments.printerLightB
            )
        }
        val densityOffset = print.densityOffset + c.printAdjustments.densityOffset
        val shadowTint = if (stock.mono) floatArrayOf(0f, 0f, 0f) else print.shadowTint.copyOf()
        val highlightTint = if (stock.mono) floatArrayOf(0f, 0f, 0f) else print.highlightTint.copyOf()
        val grainEff = (stock.baseGrain * c.emulsionOverrides.grainScale * (1.0f + 0.25f * max(push, 0.0f)))
            .coerceIn(0.0f, 1.0f)

        return ResolvedDigitalFilmRuntime(
            mSensColMajor = toColMajor(stock.mSensRowMajor),
            mDirColMajor = toColMajor(stock.mDirRowMajor),
            dyeCrossColMajor = toColMajor(stock.dyeCrossRowMajor),
            mPrintColMajor = toColMajor(print.mPrintRowMajor),
            dMin = stock.dMin.copyOf(),
            dMax = stock.dMax.copyOf(),
            kHd = kHd,
            e0 = stock.e0.copyOf(),
            nu = stock.nu.copyOf(),
            evShiftEff = evShiftEff,
            dMask = stock.dMask.copyOf(),
            maskConsume = stock.maskConsume,
            dSeenBase = dSeenBase,
            dSeenMid18 = dSeenMid18,
            dAnchorNeg = dAnchorNeg,
            gammaPrintEff = gammaPrintEff,
            printerLights = printerLights,
            densityOffset = densityOffset,
            blackLift = print.blackLift,
            shoulderSoftness = print.shoulderSoftness,
            shadowTint = shadowTint,
            highlightTint = highlightTint,
            mono = stock.mono,
            viewMode = viewMode.wireIndex,
            grainEff = grainEff,
            glow = c.optics.glow,
            halation = c.optics.halation,
            caStrength = c.optics.caStrength,
            edgeSoftness = c.optics.edgeSoftness,
            vignette = c.optics.vignette,
            autoMetering = c.printAdjustments.autoMetering
        )
    }

    /**
     * Decoupled neutral Layer-2 optical finish for 3D LUT Mode 4 (never inherits last Digital Film stock).
     */
    fun resolveLutOpticalFinish(): ResolvedDigitalFilmRuntime {
        val base = resolve(DigitalFilmRecipe.forEmulsion(DigitalEmulsionCatalog.ID_DEFAULT))
        return base.copy(
            mono = false,
            grainEff = 0.18f,
            glow = 0.14f,
            halation = 0.06f,
            caStrength = 0.10f,
            edgeSoftness = 0.08f,
            vignette = 0.12f,
            autoMetering = false
        )
    }

    /**
     * Purified neutral Rec.709 AgX highlight-protection base for Rec.709 Creative LUTs.
     */
    fun evaluateNeutralLutBaseRec709(linearRec709: FloatArray): FloatArray {
        val c = floatArrayOf(max(0f, linearRec709[0]), max(0f, linearRec709[1]), max(0f, linearRec709[2]))
        val alpha = 0.45f + 0.55f * 0.62f
        val v = blendIdentityMul(K_AGX_INSET_ROW, alpha, c)
        val kY0 = 0.461f
        val s = 0.175f
        val pS = 2.15f - 0.55f * 0.62f
        val pT = 1.45f + 1.05f * 0.15f
        val yLin = FloatArray(3) { i ->
            val t = ln(max(v[i], 1e-6f) / 0.18f) / ln(2.0f)
            val ySrgb = if (t >= 0.0f) {
                val u = (s * t) / (1.0f - kY0)
                (kY0 + (1.0f - kY0) * (u / (1.0f + u.pow(pS)).pow(1.0f / pS))).coerceIn(0.0f, 1.0f)
            } else {
                val u = (s * (-t)) / kY0
                (kY0 - kY0 * (u / (1.0f + u.pow(pT)).pow(1.0f / pT))).coerceIn(0.0f, 1.0f)
            }
            srgbToLinear(ySrgb)
        }
        val outLin = blendIdentityMul(K_AGX_OUTSET_ROW, alpha * 0.90f, yLin)
        val peak = max(outLin[0], max(outLin[1], outLin[2]))
        if (peak > 1.0f) {
            val inv = 1.0f / peak
            outLin[0] *= inv; outLin[1] *= inv; outLin[2] *= inv
        }
        return FloatArray(3) { i -> linearToSrgb(outLin[i].coerceIn(0.0f, 1.0f)) }
    }

    /**
     * Scene-key-aware auto-metering from ~64x64 linear Rec.2020 samples.
     */
    fun computeSceneKeyAutoMeter(
        rec2020Samples: List<FloatArray>,
        rt: ResolvedDigitalFilmRuntime,
        printStyleIndex: Int
    ): AutoMeterAdjustment {
        if (rec2020Samples.isEmpty()) return AutoMeterAdjustment()
        val expStrength = if (printStyleIndex == 2) 0.18f else 0.24f
        val balStrength = if (printStyleIndex == 2) 0.10f else 0.14f

        val lumaList = FloatArray(rec2020Samples.size)
        val rList = FloatArray(rec2020Samples.size)
        val gList = FloatArray(rec2020Samples.size)
        val bList = FloatArray(rec2020Samples.size)

        for (idx in rec2020Samples.indices) {
            val s = rec2020Samples[idx]
            val eLin = mulColMajor(rt.mSensColMajor, floatArrayOf(max(0f, s[0]), max(0f, s[1]), max(0f, s[2])))
            val dRaw = FloatArray(3)
            for (i in 0 until 3) {
                val eLog = log10(max(eLin[i], 1e-6f) / 0.18f) + rt.evShiftEff[i]
                val arg = (rt.kHd[i] * (eLog - rt.e0[i])).coerceIn(-40.0f, 40.0f)
                val denom = (1.0f + rt.nu[i] * exp(-arg)).pow(1.0f / rt.nu[i])
                dRaw[i] = rt.dMin[i] + (rt.dMax[i] - rt.dMin[i]) / denom
            }
            val delta0 = floatArrayOf(max(0f, dRaw[0] - rt.dMin[0]), max(0f, dRaw[1] - rt.dMin[1]), max(0f, dRaw[2] - rt.dMin[2]))
            val deltaDir = mulColMajor(rt.mDirColMajor, delta0)
            val dNeg = FloatArray(3) { i ->
                val d = max(0f, deltaDir[i])
                val u = (d / (rt.dMax[i] - rt.dMin[i])).coerceIn(0f, 1f)
                rt.dMin[i] + d + rt.dMask[i] * (1f - rt.maskConsume * u)
            }
            val dSeen = mulColMajor(rt.dyeCrossColMajor, dNeg)
            val dRel = FloatArray(3) { i -> (dSeen[i] - rt.dSeenBase[i]) - (rt.dSeenMid18[i] - rt.dSeenBase[i]) }
            rList[idx] = dRel[0]
            gList[idx] = dRel[1]
            bList[idx] = dRel[2]
            lumaList[idx] = 0.2126f * dRel[0] + 0.7152f * dRel[1] + 0.0722f * dRel[2]
        }

        lumaList.sort()
        rList.sort(); gList.sort(); bList.sort()
        val mid = rec2020Samples.size / 2
        val medD = lumaList[mid]
        val autoExp = if (medD < -0.22f) {
            (-medD * expStrength * 0.20f).coerceIn(0.0f, 0.04f)
        } else {
            (-medD * expStrength).coerceIn(-0.10f, 0.08f)
        }

        var balR = 0f; var balG = 0f; var balB = 0f
        if (!rt.mono) {
            val meanRgb = (rList[mid] + gList[mid] + bList[mid]) / 3.0f
            balR = (-(rList[mid] - meanRgb) * balStrength).coerceIn(-0.05f, 0.05f)
            balG = (-(gList[mid] - meanRgb) * balStrength).coerceIn(-0.05f, 0.05f)
            balB = (-(bList[mid] - meanRgb) * balStrength).coerceIn(-0.05f, 0.05f)
        }
        return AutoMeterAdjustment(autoExp, balR, balG, balB)
    }

    /**
     * Deterministic 128x128 tileable high-pass Blue Noise texture (0..255 centered at 128).
     */
    fun generateTileableBlueNoise128(): ByteArray {
        val n = 128
        val white = FloatArray(n * n)
        var state = 0x9E3779B9.toInt()
        for (i in white.indices) {
            state = state xor (state shl 13)
            state = state xor (state ushr 17)
            state = state xor (state shl 5)
            val u = (state ushr 8).toFloat() / 16777216.0f
            white[i] = u * 2.0f - 1.0f
        }
        var cur = white
        repeat(2) {
            val next = FloatArray(n * n)
            for (y in 0 until n) {
                val ym = (y - 1 + n) and 127
                val yp = (y + 1) and 127
                for (x in 0 until n) {
                    val xm = (x - 1 + n) and 127
                    val xp = (x + 1) and 127
                    val avg = (
                        cur[ym * n + xm] + cur[ym * n + x] + cur[ym * n + xp] +
                        cur[y * n + xm] + cur[y * n + x] + cur[y * n + xp] +
                        cur[yp * n + xm] + cur[yp * n + x] + cur[yp * n + xp]
                    ) / 9.0f
                    next[y * n + x] = cur[y * n + x] - avg
                }
            }
            cur = next
        }
        var sumSq = 0.0
        for (v in cur) sumSq += v * v
        val std = kotlin.math.sqrt(sumSq / cur.size).toFloat().coerceAtLeast(1e-6f)
        return ByteArray(n * n) { i ->
            val norm = (cur[i] / (std * 2.6f)).coerceIn(-1.0f, 1.0f)
            ((norm * 0.5f + 0.5f) * 255.0f + 0.5f).toInt().coerceIn(0, 255).toByte()
        }
    }

    private fun mulColMajor(cm: FloatArray, v: FloatArray): FloatArray = floatArrayOf(
        cm[0] * v[0] + cm[3] * v[1] + cm[6] * v[2],
        cm[1] * v[0] + cm[4] * v[1] + cm[7] * v[2],
        cm[2] * v[0] + cm[5] * v[1] + cm[8] * v[2]
    )

    private fun srgbToLinear(c: Float): Float {
        val v = c.coerceIn(0.0f, 1.0f)
        return if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
    }

    private fun linearToSrgb(c: Float): Float {
        val v = max(0.0f, c)
        return if (v <= 0.0031308f) 12.92f * v else (1.055f * v.pow(1.0f / 2.4f) - 0.055f).coerceIn(0.0f, 1.0f)
    }

    private val M_2020_TO_709_ROW = floatArrayOf(
        1.6604910f, -0.5876411f, -0.0728499f,
        -0.1245505f, 1.1328999f, -0.0083494f,
        -0.0181508f, -0.1005789f, 1.1187297f
    )

    private val K_AGX_INSET_ROW = floatArrayOf(
        0.8566271533f, 0.0951212405f, 0.0482516061f,
        0.1373189729f, 0.7612419906f, 0.1014390365f,
        0.1118982130f, 0.0767994186f, 0.8113023684f
    )

    private val K_AGX_OUTSET_ROW = floatArrayOf(
        1.1974410769f, -0.1442615127f, -0.0531795642f,
        -0.1964746263f, 1.3540951315f, -0.1576205051f,
        -0.1465574171f, -0.1082840588f, 1.2548414759f
    )

    private fun blendIdentityMul(m: FloatArray, alpha: Float, v: FloatArray): FloatArray {
        val inv = 1.0f - alpha
        return floatArrayOf(
            (inv + alpha * m[0]) * v[0] + (alpha * m[1]) * v[1] + (alpha * m[2]) * v[2],
            (alpha * m[3]) * v[0] + (inv + alpha * m[4]) * v[1] + (alpha * m[5]) * v[2],
            (alpha * m[6]) * v[0] + (alpha * m[7]) * v[1] + (inv + alpha * m[8]) * v[2]
        )
    }

    /**
     * Pure JVM reference implementation of DigitalFilmEngine::applyDigitalFilmCoreRec2020.
     */
    fun evaluateCoreRec2020(linearRec2020: FloatArray, rt: ResolvedDigitalFilmRuntime): FloatArray {
        val clampedIn = floatArrayOf(
            max(0.0f, linearRec2020[0]),
            max(0.0f, linearRec2020[1]),
            max(0.0f, linearRec2020[2])
        )
        val eLin = mulColMajor(rt.mSensColMajor, clampedIn)
        val dRaw = FloatArray(3)
        for (i in 0 until 3) {
            val eLog = log10(max(eLin[i], 1e-6f) / 0.18f) + rt.evShiftEff[i]
            val arg = (rt.kHd[i] * (eLog - rt.e0[i])).coerceIn(-40.0f, 40.0f)
            val denom = (1.0f + rt.nu[i] * exp(-arg)).pow(1.0f / rt.nu[i])
            dRaw[i] = rt.dMin[i] + (rt.dMax[i] - rt.dMin[i]) / denom
        }
        val delta0 = floatArrayOf(
            max(0.0f, dRaw[0] - rt.dMin[0]),
            max(0.0f, dRaw[1] - rt.dMin[1]),
            max(0.0f, dRaw[2] - rt.dMin[2])
        )
        val deltaDir = mulColMajor(rt.mDirColMajor, delta0)
        val dNeg = FloatArray(3)
        for (i in 0 until 3) {
            val d = max(0.0f, deltaDir[i])
            val u = (d / (rt.dMax[i] - rt.dMin[i])).coerceIn(0.0f, 1.0f)
            dNeg[i] = rt.dMin[i] + d + rt.dMask[i] * (1.0f - rt.maskConsume * u)
        }
        val dSeen = mulColMajor(rt.dyeCrossColMajor, dNeg)

        if (rt.viewMode == DigitalFilmViewMode.NEGATIVE.wireIndex) {
            return FloatArray(3) { i ->
                val expArg = (-(dSeen[i] - rt.dAnchorNeg[i])).coerceIn(-4.0f, 1.0f)
                val tView = exp(expArg * LN_10).coerceIn(0.0f, 1.0f)
                linearToSrgb(tView)
            }
        }

        val ePrint = FloatArray(3) { i ->
            val dRel = (dSeen[i] - rt.dSeenBase[i]) - (rt.dSeenMid18[i] - rt.dSeenBase[i]) +
                rt.printerLights[i] + rt.densityOffset
            val expArg = (rt.gammaPrintEff * dRel).coerceIn(-3.5f, 3.5f)
            0.18f * exp(expArg * LN_10)
        }

        val rgb709 = if (!rt.mono) {
            val print2020 = mulRowMajor(
                floatArrayOf(
                    rt.mPrintColMajor[0], rt.mPrintColMajor[3], rt.mPrintColMajor[6],
                    rt.mPrintColMajor[1], rt.mPrintColMajor[4], rt.mPrintColMajor[7],
                    rt.mPrintColMajor[2], rt.mPrintColMajor[5], rt.mPrintColMajor[8]
                ),
                ePrint
            )
            val r709 = mulRowMajor(M_2020_TO_709_ROW, floatArrayOf(max(0f, print2020[0]), max(0f, print2020[1]), max(0f, print2020[2])))
            floatArrayOf(max(0f, r709[0]), max(0f, r709[1]), max(0f, r709[2]))
        } else {
            ePrint
        }

        val alpha = 0.40f + 0.45f * rt.shoulderSoftness
        val v = blendIdentityMul(K_AGX_INSET_ROW, alpha, rgb709)
        val pS = 2.05f - 0.45f * rt.shoulderSoftness
        val pT = 1.65f
        val kY0 = 0.461f
        val s = 0.175f
        val ySrgb = FloatArray(3) { i ->
            val t = (ln(max(v[i], 1e-6f) / 0.18f) / ln(2.0f))
            if (t >= 0.0f) {
                val u = (s * t) / (1.0f - kY0)
                (kY0 + (1.0f - kY0) * (u / (1.0f + u.pow(pS)).pow(1.0f / pS))).coerceIn(0.0f, 1.0f)
            } else {
                val u = (s * (-t)) / kY0
                (kY0 - kY0 * (u / (1.0f + u.pow(pT)).pow(1.0f / pT))).coerceIn(0.0f, 1.0f)
            }
        }
        val yLin = FloatArray(3) { i -> srgbToLinear(ySrgb[i]) }
        val outLin = blendIdentityMul(K_AGX_OUTSET_ROW, alpha * 0.90f, yLin)
        val peak = max(outLin[0], max(outLin[1], outLin[2]))
        if (peak > 1.0f) {
            val inv = 1.0f / peak
            outLin[0] *= inv
            outLin[1] *= inv
            outLin[2] *= inv
        }

        val outSrgb = FloatArray(3) { i -> linearToSrgb(outLin[i].coerceIn(0.0f, 1.0f)) }
        if (!rt.mono) {
            val luma = 0.2126f * outSrgb[0] + 0.7152f * outSrgb[1] + 0.0722f * outSrgb[2]
            val wSh = 4.0f * (1.0f - luma) * (1.0f - luma) * luma
            val wHi = 4.0f * luma * luma * (1.0f - luma)
            for (i in 0 until 3) {
                outSrgb[i] = (outSrgb[i] + wSh * rt.shadowTint[i] + wHi * rt.highlightTint[i]).coerceIn(0.0f, 1.0f)
            }
        }
        if (rt.blackLift > 0.0f) {
            for (i in 0 until 3) {
                outSrgb[i] = (rt.blackLift + (1.0f - rt.blackLift) * outSrgb[i]).coerceIn(0.0f, 1.0f)
            }
        }
        return outSrgb
    }
}
