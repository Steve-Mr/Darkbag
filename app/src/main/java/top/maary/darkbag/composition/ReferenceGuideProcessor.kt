package top.maary.darkbag.composition

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import top.maary.darkbag.models.ReferenceOverlayConfig
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Decodes user-selected reference images and generates lightweight Sobel edge-trace PNG overlays
 * off the UI thread for "Onion Skin" composition replication.
 */
object ReferenceGuideProcessor {

    private const val TAG = "ReferenceGuideProcessor"
    private const val MAX_DIMENSION_PX = 720

    fun getRefsDir(context: Context): File {
        return File(context.filesDir, "composition_refs")
    }

    fun importFromUri(context: Context, uri: Uri, templateId: String): ReferenceOverlayConfig? {
        return try {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            } ?: return null

            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, MAX_DIMENSION_PX)
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            var oriented: Bitmap? = null
            var scaled: Bitmap? = null
            var edgeBitmap: Bitmap? = null
            try {
                val orientation = resolver.openInputStream(uri)?.use { stream ->
                    runCatching {
                        ExifInterface(stream).getAttributeInt(
                            ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL
                        )
                    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                } ?: ExifInterface.ORIENTATION_NORMAL

                val orientedBmp = applyExifOrientation(decoded, orientation)
                oriented = orientedBmp
                val scaledBmp = scaleDownIfNeeded(orientedBmp, MAX_DIMENSION_PX)
                scaled = scaledBmp

                val refsDir = getRefsDir(context)
                if (!refsDir.exists()) refsDir.mkdirs()

                val origFile = File(refsDir, "${templateId}_orig.jpg")
                FileOutputStream(origFile).use { out ->
                    scaledBmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
                }

                val edgeBmp = extractEdgeBitmap(scaledBmp)
                edgeBitmap = edgeBmp
                val edgeFile = File(refsDir, "${templateId}_edge.png")
                FileOutputStream(edgeFile).use { out ->
                    edgeBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                }

                ReferenceOverlayConfig(
                    imagePath = origFile.absolutePath,
                    edgeTracePath = edgeFile.absolutePath,
                    edgeTraceEnabled = true,
                    opacity = 0.45f,
                    scale = 1.0f,
                    offsetX = 0f,
                    offsetY = 0f,
                    imageWidth = scaledBmp.width,
                    imageHeight = scaledBmp.height
                )
            } finally {
                edgeBitmap?.let { if (it !== scaled && !it.isRecycled) it.recycle() }
                scaled?.let { if (it !== oriented && !it.isRecycled) it.recycle() }
                oriented?.let { if (it !== decoded && !it.isRecycled) it.recycle() }
                if (!decoded.isRecycled) decoded.recycle()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to import reference image for $templateId", e)
            null
        }
    }

    /**
     * Converts [source] into a transparent ARGB_8888 bitmap with white Sobel edges
     * using adaptive mean/stddev thresholding.
     */
    fun extractEdgeBitmap(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val count = w * h
        if (w < 3 || h < 3) {
            return Bitmap.createBitmap(max(1, w), max(1, h), Bitmap.Config.ARGB_8888)
        }

        val pixels = IntArray(count)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val luma = FloatArray(count)
        for (i in 0 until count) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            luma[i] = 0.299f * r + 0.587f * g + 0.114f * b
        }

        // Light 3x3 box blur to suppress fine noise/grain
        val blurred = FloatArray(count)
        for (y in 0 until h) {
            val ym = max(0, y - 1) * w
            val y0 = y * w
            val yp = kotlin.math.min(h - 1, y + 1) * w
            for (x in 0 until w) {
                val xm = max(0, x - 1)
                val xp = kotlin.math.min(w - 1, x + 1)
                val sum =
                    luma[ym + xm] + luma[ym + x] + luma[ym + xp] +
                        luma[y0 + xm] + luma[y0 + x] + luma[y0 + xp] +
                        luma[yp + xm] + luma[yp + x] + luma[yp + xp]
                blurred[y0 + x] = sum / 9f
            }
        }

        val mag = FloatArray(count)
        var sumMag = 0.0
        var sumMagSq = 0.0
        val innerCount = (w - 2) * (h - 2)
        for (y in 1 until h - 1) {
            val ym = (y - 1) * w
            val y0 = y * w
            val yp = (y + 1) * w
            for (x in 1 until w - 1) {
                val tl = blurred[ym + x - 1]
                val tc = blurred[ym + x]
                val tr = blurred[ym + x + 1]
                val ml = blurred[y0 + x - 1]
                val mr = blurred[y0 + x + 1]
                val bl = blurred[yp + x - 1]
                val bc = blurred[yp + x]
                val br = blurred[yp + x + 1]

                val gx = -tl + tr - 2f * ml + 2f * mr - bl + br
                val gy = -tl - 2f * tc - tr + bl + 2f * bc + br
                val g = sqrt((gx * gx + gy * gy).toDouble()).toFloat()
                mag[y0 + x] = g
                sumMag += g
                sumMagSq += g * g
            }
        }

        val mean = (sumMag / innerCount).toFloat()
        val variance = ((sumMagSq / innerCount) - (mean * mean)).coerceAtLeast(0.0)
        val std = sqrt(variance).toFloat()
        val low = max(18f, mean + 0.9f * std)
        val high = max(low + 35f, mean + 2.8f * std)
        val invRange = 1f / (high - low)

        val outPixels = IntArray(count)
        for (i in 0 until count) {
            val g = mag[i]
            if (g <= low) {
                outPixels[i] = Color.TRANSPARENT
            } else {
                val t = ((g - low) * invRange).coerceIn(0f, 1f)
                val alpha = (t * 255f).toInt().coerceIn(0, 255)
                outPixels[i] = (alpha shl 24) or 0x00FFFFFF
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(outPixels, 0, w, 0, 0, w, h)
        return out
    }

    internal fun computeInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        var longest = max(width, height)
        while (longest / sample > maxDim * 2) {
            sample *= 2
        }
        return sample
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / longest.toFloat()
        val targetW = max(1, (bitmap.width * ratio).toInt())
        val targetH = max(1, (bitmap.height * ratio).toInt())
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
}
