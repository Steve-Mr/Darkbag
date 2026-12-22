package top.maary.darkbag.ui.bento

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import android.widget.CompoundButton
import com.google.android.material.card.MaterialCardView
import top.maary.darkbag.R
import top.maary.darkbag.modes.CaptureMode
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BentoUiKitTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        context = android.view.ContextThemeWrapper(app, R.style.AppTheme)
    }

    @Test
    fun testBentoContainerRoleMapping() {
        assertEquals(BentoContainerRole.TERTIARY_CONTAINER, BentoContainerRole.fromCaptureMode(CaptureMode.HALF_FRAME_SBS))
        assertEquals(BentoContainerRole.TERTIARY_CONTAINER, BentoContainerRole.fromCaptureMode(CaptureMode.HALF_FRAME_TB))
        assertEquals(BentoContainerRole.SECONDARY_CONTAINER, BentoContainerRole.fromCaptureMode(CaptureMode.MULTI_CAMERA))
        assertEquals(BentoContainerRole.SURFACE_CONTAINER, BentoContainerRole.fromCaptureMode(CaptureMode.NORMAL))

        val resolved = BentoContainerRole.TERTIARY_CONTAINER.resolveColor(context)
        assertNotEquals(0, resolved)
    }

    @Test
    fun testBentoTrayCardDefaultsAndModeReactivity() {
        val card = BentoTrayCard(context)
        val density = context.resources.displayMetrics.density

        // Default constraints: strokeWidth = 0dp, radius = 26dp, padding = 10dp
        assertEquals(0, card.strokeWidth)
        assertEquals((26f * density).roundToInt(), card.radius.roundToInt())
        assertEquals((10f * density).toInt(), card.contentPaddingLeft)
        assertEquals((10f * density).toInt(), card.contentPaddingTop)

        // Mode reactivity: half-frame mode updates background color synchronously when detached and maintains 0dp stroke
        card.setCaptureMode(CaptureMode.HALF_FRAME_SBS, animated = true)
        assertEquals(0, card.strokeWidth)
        assertEquals(BentoContainerRole.TERTIARY_CONTAINER.resolveColor(context), card.cardBackgroundColor.defaultColor)

        // Multi-cam mode
        card.setCaptureMode(CaptureMode.MULTI_CAMERA, animated = false)
        assertEquals(0, card.strokeWidth)
        assertEquals(BentoContainerRole.SECONDARY_CONTAINER.resolveColor(context), card.cardBackgroundColor.defaultColor)

        // Container role update
        card.setContainerRole(BentoContainerRole.ERROR_CONTAINER, animated = false)
        assertEquals(0, card.strokeWidth)
        assertEquals(BentoContainerRole.ERROR_CONTAINER.resolveColor(context), card.cardBackgroundColor.defaultColor)
    }

    @Test
    fun testBentoTileButtonSquircleMorphing() {
        val button = BentoTileButton(context)
        val density = context.resources.displayMetrics.density

        // Default: 14dp radius, borderless porcelain
        assertEquals((14f * density).roundToInt(), button.cornerRadius)
        assertEquals(0, button.strokeWidth)
        assertFalse(button.isSelected)

        // Active squircle morphing: 10dp radius, 1.5dp stroke
        button.setActiveSquircle(true)
        assertEquals((10f * density).roundToInt(), button.cornerRadius)
        assertEquals((1.5f * density).roundToInt(), button.strokeWidth)
        assertTrue(button.isSelected)

        // Return to inactive: 14dp radius, 0 stroke
        button.setActiveSquircle(false)
        assertEquals((14f * density).roundToInt(), button.cornerRadius)
        assertEquals(0, button.strokeWidth)
        assertFalse(button.isSelected)

        // Telemetry formatting
        button.setTelemetry("TEST", "Active")
        assertTrue(button.text.contains("TEST"))
    }

    @Test
    fun testBentoSwitchTile() {
        val switchTile = BentoSwitchTile(context)
        val density = context.resources.displayMetrics.density

        assertEquals((14f * density).roundToInt(), switchTile.radius.roundToInt())
        assertEquals(0, switchTile.strokeWidth)
        assertTrue(switchTile.isCheckable)
        assertFalse(switchTile.switchView.isClickable)
        assertFalse(switchTile.switchView.isFocusable)
        assertFalse(switchTile.isChecked)
        assertFalse(switchTile.switchView.isChecked)
        assertNull(switchTile.checkedIcon)

        // Setting isChecked = true/false updates visual and switchView state
        switchTile.isChecked = true
        assertTrue(switchTile.isChecked)
        assertTrue(switchTile.switchView.isChecked)
        assertNull(switchTile.checkedIcon)

        // Ensure attempting to set checked icon is a no-op and remains null
        val testDrawable = context.getDrawable(android.R.drawable.ic_menu_camera)
        assertNotNull(testDrawable)
        switchTile.checkedIcon = testDrawable
        assertNull(switchTile.checkedIcon)
        switchTile.setCheckedIconResource(android.R.drawable.ic_menu_camera)
        assertNull(switchTile.checkedIcon)

        switchTile.isChecked = false
        assertFalse(switchTile.isChecked)
        assertFalse(switchTile.switchView.isChecked)
        assertNull(switchTile.checkedIcon)

        // Title and badge styling
        switchTile.setTitle("Optical Stabilization")
        switchTile.setBadge("OIS", BentoSwitchTile.BentoBadgeStyle.PRIMARY)

        // Tapping / clicking the switch tile toggles both tile and switchView and dispatches lambda listener
        var lambdaCallbackCount = 0
        var lastLambdaChecked = false
        switchTile.setOnCheckedChangeListener { view, isChecked ->
            assertSame(switchTile, view)
            lambdaCallbackCount++
            lastLambdaChecked = isChecked
        }

        switchTile.performClick()
        assertTrue(switchTile.isChecked)
        assertTrue(switchTile.switchView.isChecked)
        assertEquals(1, lambdaCallbackCount)
        assertTrue(lastLambdaChecked)

        switchTile.performClick()
        assertFalse(switchTile.isChecked)
        assertFalse(switchTile.switchView.isChecked)
        assertEquals(2, lambdaCallbackCount)
        assertFalse(lastLambdaChecked)

        // MaterialCardView.OnCheckedChangeListener convention
        var cardCallbackCount = 0
        var lastCardChecked = false
        switchTile.setOnCheckedChangeListener(MaterialCardView.OnCheckedChangeListener { card, isChecked ->
            assertSame(switchTile, card)
            cardCallbackCount++
            lastCardChecked = isChecked
        })

        switchTile.performClick()
        assertTrue(switchTile.isChecked)
        assertTrue(switchTile.switchView.isChecked)
        assertEquals(1, cardCallbackCount)
        assertTrue(lastCardChecked)

        // CompoundButton.OnCheckedChangeListener convention
        var compoundCallbackCount = 0
        var lastCompoundChecked = false
        switchTile.setOnCheckedChangeListener(CompoundButton.OnCheckedChangeListener { buttonView, isChecked ->
            assertSame(switchTile.switchView, buttonView)
            compoundCallbackCount++
            lastCompoundChecked = isChecked
        })

        switchTile.performClick()
        assertFalse(switchTile.isChecked)
        assertFalse(switchTile.switchView.isChecked)
        assertEquals(1, compoundCallbackCount)
        assertFalse(lastCompoundChecked)

        // Verify synchronous state availability inside OnCheckedChangeListener callback (no one-step lag)
        var capturedTileCheckedInCallback = false
        var capturedSwitchViewCheckedInCallback = false
        switchTile.setOnCheckedChangeListener(MaterialCardView.OnCheckedChangeListener { card, isChecked ->
            capturedTileCheckedInCallback = (card as BentoSwitchTile).isChecked
            capturedSwitchViewCheckedInCallback = card.switchView.isChecked
        })
        switchTile.performClick()
        assertTrue(capturedTileCheckedInCallback)
        assertTrue(capturedSwitchViewCheckedInCallback)
    }

    @Test
    fun testBentoRowLayoutGutterBalancing() {
        val row = BentoRowLayout(context)
        val density = context.resources.displayMetrics.density
        val halfGutterPx = (4f * density).toInt()

        val child1 = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, (48 * density).toInt(), 1f)
        }
        val child2 = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, (48 * density).toInt(), 1f)
        }

        row.addView(child1)
        row.addView(child2)

        val lp1 = child1.layoutParams as LinearLayout.LayoutParams
        val lp2 = child2.layoutParams as LinearLayout.LayoutParams

        assertEquals(0, lp1.marginStart)
        assertEquals(halfGutterPx, lp1.marginEnd)

        assertEquals(halfGutterPx, lp2.marginStart)
        assertEquals(0, lp2.marginEnd)

        // Adaptive height test
        row.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0)
        row.applyAdaptiveHeight(BentoRowLayout.RowScreenTier.COMPACT)
        assertEquals((46 * density).toInt(), row.layoutParams.height)

        row.applyAdaptiveHeight(BentoRowLayout.RowScreenTier.STANDARD)
        assertEquals((54 * density).toInt(), row.layoutParams.height)
    }

    @Test
    fun testLookSwatchTileButtonUsesBentoCornerRadius() {
        val button = LookSwatchTileButton(context)
        val density = context.resources.displayMetrics.density
        assertEquals((14f * density).roundToInt(), button.cornerRadius)
        assertEquals(0, button.strokeWidth)
    }

    @Test
    fun testViewfinderCustomizerPreviewAndSpatialOrder() {
        val inflater = android.view.LayoutInflater.from(context)
        val binding = top.maary.darkbag.databinding.SheetViewfinderCustomizerBinding.inflate(inflater)
        val deckBinding = top.maary.darkbag.databinding.CameraUiContainerBinding.inflate(inflater, binding.previewDeckHost)

        // Issue #4: Close button uses centered CircleButton metrics (zero padding / insets)
        assertEquals(0, binding.btnCloseCustomizer.paddingLeft)
        assertEquals(0, binding.btnCloseCustomizer.paddingRight)
        assertEquals(0, binding.btnCloseCustomizer.insetTop)
        assertEquals(0, binding.btnCloseCustomizer.insetBottom)
        assertEquals(0, binding.btnCloseCustomizer.iconPadding)

        // Issue #3A: Preview preset badge toggles properly while unconstrained deck presetPillGroup stays GONE
        top.maary.darkbag.repository.SettingsRepository.resetForTest(context)
        val repo = top.maary.darkbag.repository.SettingsRepository.getInstance(context).apply { awaitHydratedBlocking() }
        val prefs = repo.current()
        val spec = top.maary.darkbag.ui.CameraBentoDeckView.resolveVisibilitySpec(
            prefs,
            top.maary.darkbag.viewmodel.CameraUiTier.FILM
        )
        top.maary.darkbag.ui.CameraBentoDeckView.bindAuthenticPreview(deckBinding, context, prefs, spec)
        assertEquals(View.GONE, deckBinding.presetPillGroup.visibility)
        assertEquals(View.GONE, deckBinding.btnFocusPeakingBadge?.visibility)

        top.maary.darkbag.ui.BentoDeckPreviewBinder.bindPreviewPresetBadge(binding.previewPresetBadge, context, visible = true)
        assertEquals(View.VISIBLE, binding.previewPresetBadge.visibility)
        top.maary.darkbag.ui.BentoDeckPreviewBinder.bindPreviewPresetBadge(binding.previewPresetBadge, context, visible = false)
        assertEquals(View.GONE, binding.previewPresetBadge.visibility)

        // Issue #3B: Top-to-bottom spatial ordering of the 10 switches
        val root = binding.layoutCustomizerRoot
        val expectedOrder = listOf(
            R.id.switch_preset_badge,
            R.id.switch_focus_peaking,
            R.id.switch_manual_controls,
            R.id.switch_lut_switcher,
            R.id.switch_hdr_plus,
            R.id.switch_underexposure,
            R.id.switch_mode_switch,
            R.id.switch_lens_controls,
            R.id.switch_camera_switch,
            R.id.switch_settings_button
        )
        val collected = mutableListOf<Int>()
        fun collect(v: View) {
            if (v.id in expectedOrder) collected.add(v.id)
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) collect(v.getChildAt(i))
            }
        }
        collect(root)
        assertEquals(expectedOrder, collected)
    }
}
