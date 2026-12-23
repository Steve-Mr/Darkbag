package top.maary.darkbag.composition

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ReferenceGuideProcessorTest {

    @Test
    fun extractEdgeBitmap_detectsHighContrastBoundaryAndKeepsFlatAreasTransparent() {
        val src = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(src)
        canvas.drawColor(Color.BLACK)
        val paint = Paint().apply { color = Color.WHITE }
        canvas.drawRect(20f, 20f, 44f, 44f, paint)

        val edge = ReferenceGuideProcessor.extractEdgeBitmap(src)
        assertEquals(64, edge.width)
        assertEquals(64, edge.height)

        val flatAlpha = Color.alpha(edge.getPixel(5, 5))
        assertEquals(0, flatAlpha)

        var maxBorderAlpha = 0
        for (x in 18..22) {
            maxBorderAlpha = maxOf(maxBorderAlpha, Color.alpha(edge.getPixel(x, 32)))
        }
        assertTrue("Expected bright Sobel edge on rectangle boundary", maxBorderAlpha > 150)

        edge.recycle()
        src.recycle()
    }

    @Test
    fun computeInSampleSize_scalesDownLargeImagesSafely() {
        assertEquals(1, ReferenceGuideProcessor.computeInSampleSize(720, 540, 720))
        assertEquals(4, ReferenceGuideProcessor.computeInSampleSize(3000, 4000, 720))
        assertEquals(8, ReferenceGuideProcessor.computeInSampleSize(6000, 8000, 720))
    }
}
