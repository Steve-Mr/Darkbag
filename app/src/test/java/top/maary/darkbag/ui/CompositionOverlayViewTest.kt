package top.maary.darkbag.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.R
import top.maary.darkbag.composition.BuiltInCompositionTemplates
import top.maary.darkbag.composition.CompositionAngleMath
import top.maary.darkbag.models.CompositionCategory
import top.maary.darkbag.models.CompositionOverlayMode
import top.maary.darkbag.models.CompositionTemplate
import top.maary.darkbag.models.ReferenceOverlayConfig

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CompositionOverlayViewTest {

    private lateinit var context: Context
    private lateinit var overlay: CompositionOverlayView

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.setTheme(R.style.AppTheme)
        overlay = CompositionOverlayView(context).apply {
            measure(
                View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY)
            )
            layout(0, 0, 360, 480)
        }
    }

    @Test
    fun templateVisibility_togglesGoneAndVisible() {
        overlay.template = null
        assertEquals(View.GONE, overlay.visibility)

        overlay.template = BuiltInCompositionTemplates.findById("thirds")
        assertEquals(View.VISIBLE, overlay.visibility)
    }

    @Test
    fun allBuiltInTemplates_drawWithoutErrorWithTiltSample() {
        val bitmap = Bitmap.createBitmap(360, 480, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        overlay.tiltSample = CompositionAngleMath.TiltSample(0f, 0f, 0f, 1f)

        BuiltInCompositionTemplates.ALL.forEach { tpl ->
            overlay.template = tpl
            overlay.isMirrored = false
            overlay.draw(canvas)
            overlay.isMirrored = true
            overlay.draw(canvas)
        }
        bitmap.recycle()
    }

    @Test
    fun touchEvent_ignoredWhenNotAdjusting_andConsumedInAdjustMode() {
        overlay.template = CompositionTemplate(
            id = "ref_test",
            isBuiltIn = false,
            category = CompositionCategory.REFERENCE,
            overlayMode = CompositionOverlayMode.REFERENCE_IMAGE,
            referenceConfig = ReferenceOverlayConfig(imagePath = "/tmp/none.jpg")
        )
        val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 100f, 100f, 0)
        overlay.isAdjustMode = false
        assertFalse(overlay.onTouchEvent(down))

        overlay.isAdjustMode = true
        assertTrue(overlay.onTouchEvent(down))
        down.recycle()
    }

    @Test
    fun mapVectorPoint_preservesAspectRatioInLandscapeLogicalFrame() {
        // In 480x360 landscape with preserveAspect=true, fitW = 360 * 0.75 = 270, offsetX = (480 - 270)/2 = 105
        val (leftX, midY) = CompositionOverlayView.mapVectorPoint(0f, 0.5f, 480f, 360f, preserveAspect = true, isMirrored = false)
        val (rightX, _) = CompositionOverlayView.mapVectorPoint(1f, 0.5f, 480f, 360f, preserveAspect = true, isMirrored = false)
        assertEquals(105f, leftX, 0.01f)
        assertEquals(375f, rightX, 0.01f)
        assertEquals(180f, midY, 0.01f)

        val (fullLeft, _) = CompositionOverlayView.mapVectorPoint(0f, 0.5f, 480f, 360f, preserveAspect = false, isMirrored = false)
        val (fullRight, _) = CompositionOverlayView.mapVectorPoint(1f, 0.5f, 480f, 360f, preserveAspect = false, isMirrored = false)
        assertEquals(0f, fullLeft, 0.01f)
        assertEquals(480f, fullRight, 0.01f)
    }

    @Test
    fun orientationState_rotatesAnimatesAndDrawsMismatchHintWithoutError() {
        val bitmap = Bitmap.createBitmap(360, 480, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        overlay.template = BuiltInCompositionTemplates.findById("portrait_full_standing")
        overlay.tiltSample = CompositionAngleMath.TiltSample(8f, 0f, 0f, 1f)

        val mismatchRes = top.maary.darkbag.composition.CompositionOrientationResolver.resolve(
            policy = top.maary.darkbag.models.CompositionOrientationPolicy.PORTRAIT_ONLY,
            deviceOrientationDegrees = 90,
            lastResolvedRotation = 0
        )
        overlay.setOrientationState(90, mismatchRes, animate = false)
        assertTrue(overlay.isOrientationMismatchForTest)
        assertEquals(0f, overlay.currentDrawRotationForTest, 0.01f)
        overlay.draw(canvas)

        val autoRes = top.maary.darkbag.composition.CompositionOrientationResolver.resolve(
            policy = top.maary.darkbag.models.CompositionOrientationPolicy.AUTO_ROTATE,
            deviceOrientationDegrees = 90
        )
        overlay.setOrientationState(90, autoRes, animate = true)
        assertFalse(overlay.isOrientationMismatchForTest)
        assertTrue(overlay.rotationAnimatorForTest?.isRunning == true)
        overlay.rotationAnimatorForTest?.end()
        assertEquals(270f, overlay.currentDrawRotationForTest, 0.01f)
        overlay.draw(canvas)

        // Detach cancels active animator cleanly
        overlay.setOrientationState(0, top.maary.darkbag.composition.CompositionOrientationResolver.resolve(
            policy = top.maary.darkbag.models.CompositionOrientationPolicy.AUTO_ROTATE,
            deviceOrientationDegrees = 0
        ), animate = true)
        assertTrue(overlay.rotationAnimatorForTest?.isRunning == true)
        val detachMethod = View::class.java.getDeclaredMethod("onDetachedFromWindow")
        detachMethod.isAccessible = true
        detachMethod.invoke(overlay)
        assertEquals(null, overlay.rotationAnimatorForTest)
        bitmap.recycle()
    }
}
