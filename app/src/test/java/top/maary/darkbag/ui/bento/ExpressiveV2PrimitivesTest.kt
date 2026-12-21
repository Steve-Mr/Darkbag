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
        val pill = ProTelemetryButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(180, 96)
        }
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

    @Test
    fun proTelemetryButtonLiquidMeterDrawsUnipolarAndBipolarWithoutError() {
        val pill = ProTelemetryButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(180, 96)
        }
        pill.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(180, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(96, android.view.View.MeasureSpec.EXACTLY)
        )
        pill.layout(0, 0, 180, 96)
        val bitmap = android.graphics.Bitmap.createBitmap(180, 96, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)

        // Auto state (no fill)
        pill.isAutoState = true
        pill.rangeFraction = 0.6f
        pill.draw(canvas)

        // Unipolar manual state
        pill.isAutoState = false
        pill.meterMode = ProTelemetryButton.MeterMode.UNIPOLAR
        pill.rangeFraction = 0.7f
        pill.draw(canvas)

        // Bipolar cool & warm manual states (LTR & RTL must preserve semantic polarity)
        pill.meterMode = ProTelemetryButton.MeterMode.BIPOLAR
        pill.layoutDirection = android.view.View.LAYOUT_DIRECTION_LTR
        pill.rangeFraction = 0.2f
        pill.draw(canvas)
        val ltrCoolColor = pill.lastFillColorForTest
        pill.rangeFraction = 0.85f
        pill.draw(canvas)
        val ltrWarmColor = pill.lastFillColorForTest

        pill.layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
        pill.rangeFraction = 0.2f
        pill.draw(canvas)
        val rtlCoolColor = pill.lastFillColorForTest
        pill.rangeFraction = 0.85f
        pill.draw(canvas)
        val rtlWarmColor = pill.lastFillColorForTest

        assertNotNull(ltrCoolColor)
        assertNotNull(ltrWarmColor)
        assertEquals("RTL cool polarity must match LTR cool polarity", ltrCoolColor, rtlCoolColor)
        assertEquals("RTL warm polarity must match LTR warm polarity", ltrWarmColor, rtlWarmColor)

        // ForegroundColorSpan baked by formatProTelemetry is stripped on setText for dual-ink rendering
        val spanned = top.maary.darkbag.ui.CameraBentoDeckView.formatProTelemetry("ISO", "800", true, true, context)
        pill.text = spanned
        val remainingColorSpans = (pill.text as? android.text.Spanned)
            ?.getSpans(0, pill.text.length, android.text.style.ForegroundColorSpan::class.java)
            ?: emptyArray()
        assertEquals(0, remainingColorSpans.size)

        bitmap.recycle()
    }

    @Test
    fun threeTierPersonalityAndInPlaceDialFoldingWorkCleanly() {
        val parent = androidx.constraintlayout.widget.ConstraintLayout(context)
        val binding = top.maary.darkbag.databinding.CameraUiContainerBinding.inflate(
            android.view.LayoutInflater.from(context), parent
        )
        val prefs = top.maary.darkbag.repository.DarkbagPreferences()

        // P&S: tallest shutter, hides Playground icon
        val psSpec = top.maary.darkbag.ui.BentoDeckPreviewBinder.resolveVisibilitySpec(prefs, top.maary.darkbag.viewmodel.CameraUiTier.POINT_AND_SHOOT)
        top.maary.darkbag.ui.BentoDeckPreviewBinder.applyVisibilitySpec(binding, psSpec)
        val psShutterH = binding.bentoShutterRow!!.layoutParams.height
        assertEquals(android.view.View.GONE, binding.btnBentoPlayground!!.visibility)

        // FILM: hero film row taller than PRO, shows Playground
        val filmSpec = top.maary.darkbag.ui.BentoDeckPreviewBinder.resolveVisibilitySpec(prefs, top.maary.darkbag.viewmodel.CameraUiTier.FILM)
        top.maary.darkbag.ui.BentoDeckPreviewBinder.applyVisibilitySpec(binding, filmSpec)
        val filmShutterH = binding.bentoShutterRow!!.layoutParams.height
        val filmRowH = binding.bentoFilmRow!!.layoutParams.height
        assertEquals(android.view.View.VISIBLE, binding.btnBentoPlayground!!.visibility)

        // PRO: baseline shutter & film row, generously boosted pro telemetry bar
        val dims = top.maary.darkbag.ui.BentoDeckDimensions.getBentoDimensions(context.resources)
        val density = context.resources.displayMetrics.density
        val proSpec = top.maary.darkbag.ui.BentoDeckPreviewBinder.resolveVisibilitySpec(prefs, top.maary.darkbag.viewmodel.CameraUiTier.PRO)
        top.maary.darkbag.ui.BentoDeckPreviewBinder.applyVisibilitySpec(binding, proSpec)
        val proShutterH = binding.bentoShutterRow!!.layoutParams.height
        val proRowH = binding.bentoFilmRow!!.layoutParams.height
        val proBarH = binding.proInfoBarCard.layoutParams.height

        assertTrue("Expected PRO shutter ($proShutterH) >= baseline (${(dims.shutterRowDp * density).roundToInt()})", proShutterH >= (dims.shutterRowDp * density).roundToInt())
        assertTrue("Expected PRO bar ($proBarH) > baseline (${(dims.proBarDp * density).roundToInt()})", proBarH > (dims.proBarDp * density).roundToInt())
        assertTrue("Expected P&S ($psShutterH) > FILM ($filmShutterH) > PRO ($proShutterH)", psShutterH > filmShutterH && filmShutterH > proShutterH)
        assertTrue("Expected FILM hero row ($filmRowH) > PRO row ($proRowH)", filmRowH > proRowH)

        // In-place morphing dial folds both bentoFilmRow and lensControlRow
        top.maary.darkbag.ui.BentoDeckPreviewBinder.applyVisibilitySpec(binding, proSpec, hasActiveManualTab = true)
        assertEquals(android.view.View.GONE, binding.bentoFilmRow!!.visibility)
        assertEquals(android.view.View.GONE, binding.lensControlRow.visibility)
    }

    @Test
    fun expressiveShutterHalfFramePreviewDrawsAndClearsCleanly() {
        val shutter = top.maary.darkbag.ui.ExpressiveShutterButton(context)
        shutter.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(240, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(120, android.view.View.MeasureSpec.EXACTLY)
        )
        shutter.layout(0, 0, 240, 120)
        val snap = android.graphics.Bitmap.createBitmap(80, 60, android.graphics.Bitmap.Config.ARGB_8888)
        snap.eraseColor(android.graphics.Color.DKGRAY)

        shutter.setHalfFrameState(enabled = true, step = 1)
        shutter.setHalfFramePreviewBitmap(snap)

        val out = android.graphics.Bitmap.createBitmap(240, 120, android.graphics.Bitmap.Config.ARGB_8888)
        shutter.draw(android.graphics.Canvas(out))

        // Clearing via step 0 / disabled should be safe
        shutter.setHalfFrameState(enabled = false, step = 0)
        shutter.draw(android.graphics.Canvas(out))

        snap.recycle()
        out.recycle()
    }
}
