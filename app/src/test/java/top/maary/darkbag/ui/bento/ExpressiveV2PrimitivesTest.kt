package top.maary.darkbag.ui.bento

import android.content.Context
import android.view.ContextThemeWrapper
import android.widget.LinearLayout
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.R
import top.maary.darkbag.ui.ProDialWheelView
import top.maary.darkbag.ui.ProTelemetryButton
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ExpressiveV2PrimitivesTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        context = ContextThemeWrapper(app, R.style.AppTheme)
    }

    @Test
    fun opticalValueTileAppliesEmphasizedAndPorcelainRolesWithoutPaddingDrift() {
        val tile = OpticalValueTile(context)
        val primary = MaterialColors.getColor(tile, android.R.attr.colorPrimary, 0)
        val onPrimary = MaterialColors.getColor(tile, com.google.android.material.R.attr.colorOnPrimary, 0)
        val surface = MaterialColors.getColor(tile, com.google.android.material.R.attr.colorSurface, 0)
        val onSurface = MaterialColors.getColor(tile, com.google.android.material.R.attr.colorOnSurface, 0)

        tile.bindValue(title = "Default Lens", value = "1.0x Wide", index = 1, size = 3, emphasized = true)
        assertEquals("1.0x Wide", tile.text.toString())
        assertEquals("Default Lens, 1.0x Wide", tile.contentDescription.toString())
        assertEquals(primary, tile.backgroundTintList?.defaultColor)
        assertEquals(onPrimary, tile.currentTextColor)
        assertTrue(tile.isSelected)
        assertNotNull(tile.cornerSpringForce)
        val firstPaddingTop = tile.paddingTop

        tile.bindValue(title = "1.0x Focal", value = "28mm", index = 1, size = 3, emphasized = false)
        assertEquals("28mm", tile.text.toString())
        assertEquals(surface, tile.backgroundTintList?.defaultColor)
        assertEquals(onSurface, tile.currentTextColor)
        assertEquals(firstPaddingTop, tile.paddingTop)
    }

    @Test
    fun proTelemetryButtonTracksDialStopFractionAndRangeFraction() {
        val root = LinearLayout(context)
        val dialRow = LinearLayout(context).apply {
            val wheel = ProDialWheelView(context).apply {
                id = R.id.dial_wheel_view
                setItems(
                    listOf(
                        ProDialWheelView.DialItem("auto", "AUTO", 0.0),
                        ProDialWheelView.DialItem("200", "200", 200.0),
                        ProDialWheelView.DialItem("400", "400", 400.0)
                    ),
                    initialIndex = 1
                )
            }
            addView(wheel)
        }
        val pillRow = LinearLayout(context)
        val pill = ProTelemetryButton(context)
        pillRow.addView(pill)
        root.addView(dialRow)
        root.addView(pillRow)

        val wheel = dialRow.findViewById<ProDialWheelView>(R.id.dial_wheel_view)
        assertEquals(0.5f, checkNotNull(wheel.stopFraction), 0.01f)

        pill.rangeFraction = 1.4f
        assertEquals(1f, checkNotNull(pill.rangeFraction), 0.001f)

        pill.bindDial(wheel)
        assertEquals(pill, wheel.readout)

        wheel.setSelectedIndex(2, animated = false)
        assertEquals(1f, checkNotNull(wheel.stopFraction), 0.01f)

        pill.bindDial(null)
        assertNull(wheel.readout)

        val singleWheel = ProDialWheelView(context).apply {
            setItems(listOf(ProDialWheelView.DialItem("auto", "AUTO", 0.0)), initialIndex = 0)
        }
        assertNull(singleWheel.stopFraction)
    }

    @Test
    fun applyCircleEarShapeMorphsBetweenCircleAndActiveSquircle() {
        val button = MaterialButton(context)
        val density = context.resources.displayMetrics.density

        M3ExpressiveMotion.applyCircleEarShape(button, isActive = false)
        assertEquals((24f * density).roundToInt(), button.cornerRadius)
        assertNotNull(button.cornerSpringForce)

        M3ExpressiveMotion.applyCircleEarShape(button, isActive = true)
        assertEquals((14f * density).roundToInt(), button.cornerRadius)

        // Detached container must be a safe no-op
        M3ExpressiveMotion.animateVisibilityTransition(LinearLayout(context))
    }
}
