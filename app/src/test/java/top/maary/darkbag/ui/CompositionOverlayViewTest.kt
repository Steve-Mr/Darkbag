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
}
