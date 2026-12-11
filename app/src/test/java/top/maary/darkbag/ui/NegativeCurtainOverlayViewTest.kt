package top.maary.darkbag.ui

import android.graphics.RectF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NegativeCurtainOverlayViewTest {

    @Test
    fun splitXAndRatioMappingClampWithinBounds() {
        val rect = RectF(100f, 50f, 900f, 650f) // width = 800
        assertEquals(500f, NegativeCurtainOverlayView.computeSplitX(rect, 0.5f), 1e-4f)
        assertEquals(140f, NegativeCurtainOverlayView.computeSplitX(rect, -1.0f), 1e-4f)
        assertEquals(860f, NegativeCurtainOverlayView.computeSplitX(rect, 2.0f), 1e-4f)

        assertEquals(0.25f, NegativeCurtainOverlayView.computeRatioFromTouchX(300f, rect), 1e-4f)
        assertEquals(NegativeCurtainOverlayView.MIN_SPLIT_RATIO, NegativeCurtainOverlayView.computeRatioFromTouchX(0f, rect), 1e-4f)
        assertEquals(NegativeCurtainOverlayView.MAX_SPLIT_RATIO, NegativeCurtainOverlayView.computeRatioFromTouchX(1200f, rect), 1e-4f)
    }

    @Test
    fun hitBandIsolatesDragHandleFromSurroundingGestures() {
        val splitX = 500f
        val hitHalfWidth = 84f // ~28dp at 3x density
        assertTrue(NegativeCurtainOverlayView.isWithinDragHitBand(500f, splitX, hitHalfWidth))
        assertTrue(NegativeCurtainOverlayView.isWithinDragHitBand(416f, splitX, hitHalfWidth))
        assertTrue(NegativeCurtainOverlayView.isWithinDragHitBand(584f, splitX, hitHalfWidth))
        assertFalse(NegativeCurtainOverlayView.isWithinDragHitBand(400f, splitX, hitHalfWidth))
        assertFalse(NegativeCurtainOverlayView.isWithinDragHitBand(600f, splitX, hitHalfWidth))
    }
}
