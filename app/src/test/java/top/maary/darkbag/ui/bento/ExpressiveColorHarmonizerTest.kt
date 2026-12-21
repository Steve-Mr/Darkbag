package top.maary.darkbag.ui.bento

import android.content.Context
import android.graphics.Color
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.R
import top.maary.darkbag.databinding.CameraUiContainerBinding
import top.maary.darkbag.databinding.FragmentImageViewerBinding
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExpressiveColorHarmonizerTest {

    private fun themedContext(): Context {
        val base = ApplicationProvider.getApplicationContext<Context>()
        return ContextThemeWrapper(base, R.style.AppTheme)
    }

    @Test
    fun testAllOpticalAccentsHarmonizeWithHighContrastContainers() {
        val view = View(themedContext())
        ExpressiveColorHarmonizer.OpticalAccent.entries.forEach { accent ->
            val harmonized = ExpressiveColorHarmonizer.harmonizeAccent(view, accent)
            assertEquals(255, Color.alpha(harmonized))

            val container = ExpressiveColorHarmonizer.harmonizedContainer(view, accent)
            val ink = ExpressiveColorHarmonizer.onHarmonizedContainer(view, container)
            val contrast = ColorUtils.calculateContrast(ink, container)
            assertTrue("Expected contrast >= 4.5 for $accent, got $contrast", contrast >= 4.5)
        }
    }

    @Test
    fun testHarmonizedLookContainerMeetsContrastContract() {
        val view = View(themedContext())
        val (bg, fg) = ExpressiveColorHarmonizer.harmonizedLookContainer(view, 0xFFCC5533.toInt())
        val contrast = ColorUtils.calculateContrast(fg, bg)
        assertTrue("Expected contrast >= 4.5 for look container, got $contrast", contrast >= 4.5)
    }

    @Test
    fun testViewerTileVerticalPaddingAndCancelSingleLine() {
        val ctx = themedContext()
        val binding = FragmentImageViewerBinding.inflate(LayoutInflater.from(ctx))
        val maxPadPx = (4f * ctx.resources.displayMetrics.density).roundToInt()

        assertTrue(
            "Expected btn3dLut vertical padding <= 4dp to avoid bottom clipping, got top=${binding.btn3dLut.paddingTop}, bottom=${binding.btn3dLut.paddingBottom}",
            binding.btn3dLut.paddingTop <= maxPadPx && binding.btn3dLut.paddingBottom <= maxPadPx
        )
        assertEquals(1, binding.btnEditCancel.maxLines)
        assertEquals(1, binding.btnEditDone.maxLines)
        assertEquals(0, binding.btnEditCancel.minWidth)
    }

    @Test
    fun testCameraLensStripUsesSquircleOuterRadius() {
        val ctx = themedContext()
        val parent = androidx.constraintlayout.widget.ConstraintLayout(ctx)
        val binding = CameraUiContainerBinding.inflate(LayoutInflater.from(ctx), parent)
        val expected14dp = (14f * ctx.resources.displayMetrics.density).roundToInt()

        assertEquals(expected14dp, binding.lensControlsCard.radius.roundToInt())
        assertEquals(expected14dp, binding.modeSwitchButton.cornerRadius)
        assertEquals(expected14dp, binding.cameraSwitchButtonAlt.cornerRadius)
    }
}
