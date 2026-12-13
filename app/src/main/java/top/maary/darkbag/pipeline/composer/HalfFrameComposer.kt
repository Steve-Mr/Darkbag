package top.maary.darkbag.pipeline.composer

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import top.maary.darkbag.pipeline.model.DigitalFilmRecipe
import top.maary.darkbag.pipeline.model.DigitalFilmRuntimeResolver
import top.maary.darkbag.pipeline.model.DigitalFilmViewMode
import top.maary.darkbag.utils.HalfFrameUtils
import kotlin.math.roundToInt

object HalfFrameComposer {
    private const val TAG = "HalfFrameComposer"

    fun resolveNegativeBaseDividerColor(recipe: DigitalFilmRecipe): Int {
        val rt = DigitalFilmRuntimeResolver.resolve(recipe.clamped(), DigitalFilmViewMode.NEGATIVE)
        val baseSrgb = DigitalFilmRuntimeResolver.evaluateCoreRec2020(
            floatArrayOf(1e-6f, 1e-6f, 1e-6f),
            rt
        )
        return Color.rgb(
            (baseSrgb[0] * 255f).roundToInt().coerceIn(0, 255),
            (baseSrgb[1] * 255f).roundToInt().coerceIn(0, 255),
            (baseSrgb[2] * 255f).roundToInt().coerceIn(0, 255)
        )
    }

    fun compose(
        frame1: Bitmap?,
        frame2: Bitmap?,
        layout: String?,
        isSwapped: Boolean = false,
        showTimestamp: Boolean = false,
        flareType: Int = -1,
        time1: Long? = null,
        time2: Long? = null,
        downsample: Boolean = false,
        dividerColor: Int = Color.BLACK
    ): Bitmap? {
        val b1 = if (isSwapped) frame2 else frame1
        val b2 = if (isSwapped) frame1 else frame2

        if (b1 == null && b2 == null) {
            return null
        }

        val actualTime1 = time1 ?: System.currentTimeMillis()
        val actualTime2 = time2 ?: System.currentTimeMillis()
        val t1 = if (isSwapped) actualTime2 else actualTime1
        val t2 = if (isSwapped) actualTime1 else actualTime2

        val isTB = layout == "TB" || layout == "Top-bottom" || layout == "上下排列" || layout?.contains("top", ignoreCase = true) == true
        val isSBS = !isTB

        var oriented1: Bitmap? = null
        var oriented2: Bitmap? = null
        var tempB1: Bitmap? = null
        var tempB2: Bitmap? = null
        var composite: Bitmap? = null

        try {
            oriented1 = b1?.let { HalfFrameUtils.ensureOrientation(it, isSBS) }
            oriented2 = b2?.let { HalfFrameUtils.ensureOrientation(it, isSBS) }

            val w1 = oriented1?.width ?: oriented2?.width ?: 0
            val h1 = oriented1?.height ?: oriented2?.height ?: 0
            val w2 = oriented2?.width ?: oriented1?.width ?: 0
            val h2 = oriented2?.height ?: oriented1?.height ?: 0

            if (w1 <= 0 || h1 <= 0 || w2 <= 0 || h2 <= 0) {
                return null
            }

            tempB1 = oriented1 ?: Bitmap.createBitmap(w2, h2, Bitmap.Config.ARGB_8888).apply { eraseColor(dividerColor) }
            tempB2 = oriented2 ?: Bitmap.createBitmap(w1, h1, Bitmap.Config.ARGB_8888).apply { eraseColor(dividerColor) }

            composite = HalfFrameUtils.composeBitmaps(tempB1, tempB2, isSBS, dividerColor)

            if (downsample) {
                val scale = 0.707f
                val scaledW = (composite.width * scale).toInt().coerceAtLeast(1)
                val scaledH = (composite.height * scale).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(composite, scaledW, scaledH, true)
                if (scaled != composite) {
                    composite.recycle()
                    composite = scaled
                }
            }

            val finalComposite = HalfFrameUtils.addEffects(
                composite,
                dateStamp = showTimestamp,
                lightLeak = flareType >= 0,
                layout = layout ?: "SBS",
                time1 = t1,
                time2 = t2,
                flareType = flareType
            )
            if (finalComposite != composite) {
                composite.recycle()
            }
            return finalComposite
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "OOM during HalfFrame composition", e)
            return null
        } catch (e: Exception) {
            Log.e(TAG, "Error during HalfFrame composition", e)
            return null
        } finally {
            if (tempB1 != null && tempB1 != oriented1) {
                tempB1.recycle()
            }
            if (tempB2 != null && tempB2 != oriented2) {
                tempB2.recycle()
            }
            if (oriented1 != null && oriented1 != b1) {
                oriented1.recycle()
            }
            if (oriented2 != null && oriented2 != b2) {
                oriented2.recycle()
            }
        }
    }
}
