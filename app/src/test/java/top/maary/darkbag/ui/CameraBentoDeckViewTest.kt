package top.maary.darkbag.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import top.maary.darkbag.R
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CameraBentoDeckViewTest {

    private lateinit var themedContext: Context

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        themedContext = android.view.ContextThemeWrapper(app, top.maary.darkbag.R.style.AppTheme)
    }

    @Test
    fun testStyleModeSwitchButtonRestingAndActive() {
        val button = MaterialButton(themedContext)
        val density = themedContext.resources.displayMetrics.density

        // Mode switches use the same resting/selected geometry as the lenses.
        CameraBentoDeckView.styleModeSwitchButton(button, isSpecialMode = false)
        assertEquals((14f * density).roundToInt(), button.cornerRadius)
        assertEquals(0, button.strokeWidth)

        // Special mode: selected with 1.5dp stroke
        CameraBentoDeckView.styleModeSwitchButton(button, isSpecialMode = true)
        assertEquals((10f * density).roundToInt(), button.cornerRadius)
        assertEquals((1.5f * density).roundToInt(), button.strokeWidth)
    }

    @Test
    fun testStyleBentoLensButton() {
        val button = MaterialButton(themedContext)
        val density = themedContext.resources.displayMetrics.density

        // Inactive: cornerRadius 14dp resting
        CameraBentoDeckView.styleBentoLensButton(button, isActive = false, isDigitalCrop = false)
        assertEquals((14f * density).roundToInt(), button.cornerRadius)
        assertEquals(0, button.strokeWidth)

        // Optical and digital choices share the same selected geometry.
        CameraBentoDeckView.styleBentoLensButton(button, isActive = true, isDigitalCrop = false)
        assertEquals((10f * density).roundToInt(), button.cornerRadius)
        assertEquals((1.5f * density).roundToInt(), button.strokeWidth)

        CameraBentoDeckView.styleBentoLensButton(button, isActive = true, isDigitalCrop = true)
        assertEquals((10f * density).roundToInt(), button.cornerRadius)
        assertEquals((1.5f * density).roundToInt(), button.strokeWidth)
        assertEquals(true, button.isSelected)
        CameraBentoDeckView.styleBentoLensButton(button, isActive = false, isDigitalCrop = false)
        assertEquals(false, button.isSelected)
        assertEquals(false, button.paint.isFakeBoldText)
        assertEquals(0, button.strokeWidth)

        // Alignment & Inset invariants
        assertEquals(android.view.Gravity.CENTER, button.gravity)
        assertEquals(0, button.insetTop)
        assertEquals(0, button.insetBottom)
        assertEquals(0, button.minHeight)
        assertEquals(0, button.minimumHeight)
    }

    @Test
    fun testStyleBentoToggleTile() {
        val button = MaterialButton(themedContext)
        val density = themedContext.resources.displayMetrics.density

        // Inactive: cornerRadius 14dp resting
        CameraBentoDeckView.styleBentoToggleTile(button, isActive = false)
        assertEquals((14f * density).roundToInt(), button.cornerRadius)
        assertEquals(0, button.strokeWidth)

        // Active and inactive states must both be restored on rebinding.
        CameraBentoDeckView.styleBentoToggleTile(button, isActive = true)
        assertEquals((10f * density).roundToInt(), button.cornerRadius)
        assertEquals(true, button.isSelected)
        CameraBentoDeckView.styleBentoToggleTile(button, isActive = false)
        assertEquals(false, button.isSelected)
        assertEquals(0, button.strokeWidth)
    }

    @Test
    fun activeParameterTracksRealStopsAndReleasesThePreviousReadout() {
        val root = android.view.LayoutInflater.from(themedContext)
            .inflate(R.layout.camera_ui_container, android.widget.FrameLayout(themedContext), true)
        val iso = root.findViewById<ProTelemetryButton>(R.id.pill_iso)
        val shutter = root.findViewById<ProTelemetryButton>(R.id.pill_shutter)
        val wheel = root.findViewById<ProDialWheelView>(R.id.dial_wheel_view)
        CameraBentoDeckView.styleBentoProPill(iso, true, false)
        assertEquals(iso, wheel.readout)
        wheel.setItems(listOf(100, 200, 400).map { ProDialWheelView.DialItem("$it", "$it", it.toDouble()) }, 1)
        assertEquals(0.5f, wheel.stopFraction)
        wheel.setSelectedIndex(2)
        assertEquals(1f, wheel.stopFraction)
        CameraBentoDeckView.styleBentoProPill(shutter, true, true)
        CameraBentoDeckView.styleBentoProPill(iso, false, true)
        assertEquals(shutter, wheel.readout)
        wheel.setItems(emptyList())
        org.junit.Assert.assertNull(wheel.stopFraction)
        CameraBentoDeckView.styleBentoProPill(shutter, false, true)
        org.junit.Assert.assertNull(wheel.readout)
    }

    @Test
    fun recipeSurfaceIsNeutralOnColoredTraysAndRestoresOnReturn() {
        val root = android.view.LayoutInflater.from(themedContext)
            .inflate(R.layout.camera_ui_container, android.widget.FrameLayout(themedContext), true)
        val deck = root.findViewById<android.view.View>(R.id.bottom_island_card)
        val tile = root.findViewById<com.google.android.material.card.MaterialCardView>(R.id.lut_switcher_button)
        val originalFill = tile.cardBackgroundColor.defaultColor
        val name = root.findViewById<android.widget.TextView>(R.id.camera_look_name)
        val category = root.findViewById<android.widget.TextView>(R.id.camera_look_category)
        val originalInk = name.currentTextColor
        for (mode in listOf(top.maary.darkbag.modes.CaptureMode.HALF_FRAME_SBS,
            top.maary.darkbag.modes.CaptureMode.MULTI_CAMERA,
            top.maary.darkbag.modes.CaptureMode.HALF_FRAME_TB,
            top.maary.darkbag.modes.CaptureMode.NORMAL)) {
            CameraBentoDeckView.styleDeckCard(deck, mode)
            val fill = tile.cardBackgroundColor.defaultColor
            assertEquals(category.currentTextColor, name.currentTextColor)
            assertEquals(14f * themedContext.resources.displayMetrics.density, tile.radius, 0.1f)
            if (mode != top.maary.darkbag.modes.CaptureMode.NORMAL) {
                val surface = com.google.android.material.color.MaterialColors.getColor(tile, com.google.android.material.R.attr.colorSurface)
                val onSurface = com.google.android.material.color.MaterialColors.getColor(tile, com.google.android.material.R.attr.colorOnSurface)
                assertEquals(surface, fill)
                assertEquals(onSurface, name.currentTextColor)
            } else {
                assertEquals(originalFill, fill)
                assertEquals(originalInk, name.currentTextColor)
            }
        }
    }

    @Test
    fun recipeContentPrioritizesLongNamesAndRestoresSwatchAfterResize() {
        val root = android.view.LayoutInflater.from(themedContext)
            .inflate(R.layout.camera_ui_container, android.widget.FrameLayout(themedContext), true)
        val swatch = root.findViewById<CameraLookSwatch>(R.id.camera_look_swatch)
        val content = swatch.parent as CameraLookContent
        val name = root.findViewById<android.widget.TextView>(R.id.camera_look_name)
        root.findViewById<android.widget.TextView>(R.id.camera_look_category).text = "Log"
        fun exact(dp: Int) = android.view.View.MeasureSpec.makeMeasureSpec(
            (dp * themedContext.resources.displayMetrics.density).roundToInt(),
            android.view.View.MeasureSpec.EXACTLY
        )
        name.text = "Film"
        content.measure(exact(192), exact(54))
        val normalWidth = swatch.measuredWidth
        val normalText = name.measuredWidth
        name.text = "A long film emulation LUT name that needs the full width".repeat(6)
        content.measure(exact(192), exact(54))
        org.junit.Assert.assertTrue(name.measuredWidth > normalText)
        content.measure(exact(116), exact(38))
        org.junit.Assert.assertTrue(name.measuredWidth > swatch.measuredWidth)
        name.text = "Film"
        content.measure(exact(192), exact(54))
        assertEquals(normalWidth, swatch.measuredWidth)
        assertEquals(normalText, name.measuredWidth)
    }

    @Test
    fun testFormatRecipeLabel() {
        assertEquals("ClassicChrome", CameraBentoDeckView.formatRecipeLabel("ClassicChrome.cube"))
        assertEquals("KodakPortra", CameraBentoDeckView.formatRecipeLabel("KodakPortra"))
        assertEquals("None", CameraBentoDeckView.formatRecipeLabel(null))
        assertEquals("None", CameraBentoDeckView.formatRecipeLabel("None"))
    }

    @Test
    fun testStyleBentoProPill() {
        val button = MaterialButton(themedContext)
        val density = themedContext.resources.displayMetrics.density

        // Resting parameter blocks are separated by their surface, not an outline.
        CameraBentoDeckView.styleBentoProPill(button, isTabActive = false, isValueManual = false)
        assertEquals((14f * density).roundToInt(), button.cornerRadius)
        assertEquals(0, button.strokeWidth)

        // Active / Tab Selected (dial open): 10dp squircle radius, 1.5dp stroke
        CameraBentoDeckView.styleBentoProPill(button, isTabActive = true, isValueManual = false)
        assertEquals((10f * density).roundToInt(), button.cornerRadius)
        assertEquals((1.5f * density).roundToInt(), button.strokeWidth)

        // Active takes precedence even if isValueManual = true
        CameraBentoDeckView.styleBentoProPill(button, isTabActive = true, isValueManual = true)
        assertEquals((10f * density).roundToInt(), button.cornerRadius)
        assertEquals((1.5f * density).roundToInt(), button.strokeWidth)

        // Manual Override (locked to manual, dial closed): secondary color, no selected tab.
        CameraBentoDeckView.styleBentoProPill(button, isTabActive = false, isValueManual = true)
        assertEquals((10f * density).roundToInt(), button.cornerRadius)
        assertEquals(false, button.isSelected)
        assertEquals((1.5f * density).roundToInt(), button.strokeWidth)
    }

    @Test
    fun testStyleBentoProLink() {
        val button = MaterialButton(themedContext)
        val density = themedContext.resources.displayMetrics.density

        // Unlinked: 14dp radius, 1dp stroke
        CameraBentoDeckView.styleBentoProLink(button, isLinked = false)
        assertEquals((14f * density).roundToInt(), button.cornerRadius)
        assertEquals((1f * density).roundToInt(), button.strokeWidth)

        // Linked: 10dp radius, 1.5dp stroke
        CameraBentoDeckView.styleBentoProLink(button, isLinked = true)
        assertEquals((10f * density).roundToInt(), button.cornerRadius)
        assertEquals((1.5f * density).roundToInt(), button.strokeWidth)
    }

    @Test
    fun testFormatProTelemetry() {
        val telemetry = CameraBentoDeckView.formatProTelemetry("ISO", "100", isTabActive = false, isValueManual = false, context = themedContext)
        assertEquals("ISO\n100", telemetry.toString())

        val spanned = telemetry as android.text.Spanned
        val spans = spanned.getSpans(0, spanned.length, Any::class.java)
        org.junit.Assert.assertTrue(spans.isNotEmpty())

        val sizeSpans = spanned.getSpans(0, spanned.length, android.text.style.AbsoluteSizeSpan::class.java)
        assertEquals(2, sizeSpans.size)

        val styleSpans = spanned.getSpans(0, spanned.length, android.text.style.StyleSpan::class.java)
        assertEquals(2, styleSpans.size)
    }

    @Test
    fun testFormatProTelemetryTruncation() {
        val longVal = "SuperDuperLongLutRecipeName"
        val telemetry = CameraBentoDeckView.formatProTelemetry("3D LUT", longVal, isTabActive = false, isValueManual = true, context = themedContext)
        val expected = "3D LUT\n" + longVal.take(15) + "…"
        assertEquals(expected, telemetry.toString())

        val alreadyEllipsized = "ShortRecipe…"
        val telemetry2 = CameraBentoDeckView.formatProTelemetry("3D LUT", alreadyEllipsized, isTabActive = false, isValueManual = true, context = themedContext)
        assertEquals("3D LUT\n$alreadyEllipsized", telemetry2.toString())
    }

    @Test
    fun testResolveScreenTier() {
        // 16:9 aspect ratio (compact)
        assertEquals(
            CameraBentoDeckView.BentoScreenTier.COMPACT,
            CameraBentoDeckView.BentoScreenTier.resolve(1.77f, 640)
        )
        // Short screen (< 720dp) even if ratio is 2.0 (compact)
        assertEquals(
            CameraBentoDeckView.BentoScreenTier.COMPACT,
            CameraBentoDeckView.BentoScreenTier.resolve(2.0f, 700)
        )
        // 18:9 aspect ratio standard (ratio 2.0f, maxDp 740)
        assertEquals(
            CameraBentoDeckView.BentoScreenTier.STANDARD,
            CameraBentoDeckView.BentoScreenTier.resolve(2.0f, 740)
        )
        // 19.5:9 aspect ratio standard (ratio 2.16f, maxDp 800)
        assertEquals(
            CameraBentoDeckView.BentoScreenTier.STANDARD,
            CameraBentoDeckView.BentoScreenTier.resolve(2.16f, 800)
        )
        // Tall flagship screen (ratio 2.22f, maxDp 880)
        assertEquals(
            CameraBentoDeckView.BentoScreenTier.TALL,
            CameraBentoDeckView.BentoScreenTier.resolve(2.22f, 880)
        )
    }

    @Test
    fun testBentoDimensionsValues() {
        val compactDims = CameraBentoDeckView.BentoDimensions(
            shutterRowDp = 68,
            lensRowDp = 38,
            recipeRowDp = 38,
            proBarDp = 38,
            dialWheelDp = 38,
            cardPaddingDp = 5,
            rowMarginDp = 3
        )
        assertEquals(68, compactDims.shutterRowDp)
        assertEquals(38, compactDims.lensRowDp)
        assertEquals(38, compactDims.recipeRowDp)
        assertEquals(38, compactDims.proBarDp)
        assertEquals(38, compactDims.dialWheelDp)
        assertEquals(5, compactDims.cardPaddingDp)
        assertEquals(3, compactDims.rowMarginDp)

        val standardDims = CameraBentoDeckView.BentoDimensions(
            shutterRowDp = 78,
            lensRowDp = 48,
            recipeRowDp = 48,
            proBarDp = 44,
            dialWheelDp = 44,
            cardPaddingDp = 8,
            rowMarginDp = 5
        )
        assertEquals(78, standardDims.shutterRowDp)
        assertEquals(48, standardDims.lensRowDp)
        assertEquals(48, standardDims.recipeRowDp)
        assertEquals(44, standardDims.proBarDp)
        assertEquals(44, standardDims.dialWheelDp)
        assertEquals(8, standardDims.cardPaddingDp)
        assertEquals(5, standardDims.rowMarginDp)

        val tallDims = CameraBentoDeckView.BentoDimensions(
            shutterRowDp = 88,
            lensRowDp = 54,
            recipeRowDp = 54,
            proBarDp = 48,
            dialWheelDp = 46,
            cardPaddingDp = 10,
            rowMarginDp = 6
        )
        assertEquals(88, tallDims.shutterRowDp)
        assertEquals(54, tallDims.lensRowDp)
        assertEquals(54, tallDims.recipeRowDp)
        assertEquals(48, tallDims.proBarDp)
        assertEquals(46, tallDims.dialWheelDp)
        assertEquals(10, tallDims.cardPaddingDp)
        assertEquals(6, tallDims.rowMarginDp)
    }

    @Test
    fun testApplyDynamicRowHeightsOnLayoutViews() {
        val root = com.google.android.material.card.MaterialCardView(themedContext).apply {
            id = R.id.bottom_island_card
        }
        val proBar = android.widget.LinearLayout(themedContext).apply {
            id = R.id.pro_info_bar_card
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 0
            )
        }
        val filmRow = android.widget.LinearLayout(themedContext).apply {
            id = R.id.bento_film_row
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 0
            )
        }
        val lensRow = android.widget.LinearLayout(themedContext).apply {
            id = R.id.lens_control_row
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 0
            )
        }
        val shutterRow = android.widget.LinearLayout(themedContext).apply {
            id = R.id.bento_shutter_row
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 0
            )
        }
        val dialWheel = android.view.View(themedContext).apply {
            id = R.id.dial_wheel_view
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 0
            )
        }
        val photoCard = android.view.View(themedContext).apply {
            id = R.id.photo_view_card
            layoutParams = android.widget.LinearLayout.LayoutParams(100, 100)
        }
        val rightStack = android.view.View(themedContext).apply {
            id = R.id.bento_right_stack
            layoutParams = android.widget.LinearLayout.LayoutParams(100, 100)
        }
        val captureBtn = android.view.View(themedContext).apply {
            id = R.id.camera_capture_button
            layoutParams = android.widget.LinearLayout.LayoutParams(100, 100)
        }
        root.addView(proBar)
        root.addView(dialWheel)
        root.addView(filmRow)
        root.addView(lensRow)
        root.addView(shutterRow)
        root.addView(photoCard)
        root.addView(rightStack)
        root.addView(captureBtn)

        CameraBentoDeckView.applyDynamicRowHeights(root)

        val density = themedContext.resources.displayMetrics.density
        val dims = CameraBentoDeckView.getBentoDimensions(themedContext.resources)
        val tier = CameraBentoDeckView.resolveScreenTier(themedContext.resources)

        assertEquals((dims.proBarDp * density).roundToInt(), proBar.layoutParams.height)
        assertEquals((dims.recipeRowDp * density).roundToInt(), filmRow.layoutParams.height)
        assertEquals((dims.lensRowDp * density).roundToInt(), lensRow.layoutParams.height)
        assertEquals((dims.shutterRowDp * density).roundToInt(), shutterRow.layoutParams.height)
        assertEquals((dims.dialWheelDp * density).roundToInt(), dialWheel.layoutParams.height)

        val expectedPhotoWidthDp = when (tier) {
            CameraBentoDeckView.BentoScreenTier.COMPACT -> 66
            CameraBentoDeckView.BentoScreenTier.STANDARD -> 72
            CameraBentoDeckView.BentoScreenTier.TALL -> 76
        }
        assertEquals((expectedPhotoWidthDp * density).roundToInt(), photoCard.layoutParams.width)

        val expectedStackWidthDp = when (tier) {
            CameraBentoDeckView.BentoScreenTier.COMPACT -> 92
            CameraBentoDeckView.BentoScreenTier.STANDARD -> 98
            CameraBentoDeckView.BentoScreenTier.TALL -> 102
        }
        assertEquals((expectedStackWidthDp * density).roundToInt(), rightStack.layoutParams.width)

        // 8. Bento Tofu Block: shutter button retains MATCH_PARENT x MATCH_PARENT instead of being shrunk to a small square
        assertEquals(android.view.ViewGroup.LayoutParams.MATCH_PARENT, captureBtn.layoutParams.width)
        assertEquals(android.view.ViewGroup.LayoutParams.MATCH_PARENT, captureBtn.layoutParams.height)

        val expectedPadding = (dims.cardPaddingDp * density).roundToInt()
        assertEquals(expectedPadding, root.contentPaddingLeft)
        assertEquals(expectedPadding, root.contentPaddingTop)
        assertEquals(expectedPadding, root.contentPaddingRight)
        assertEquals(expectedPadding, root.contentPaddingBottom)
    }

    @Test
    fun testBentoShutterTofuBlockMaintainsMatchParentAndStretchingContainer() {
        val root = com.google.android.material.card.MaterialCardView(themedContext).apply {
            id = R.id.bottom_island_card
        }
        val shutterRow = android.widget.LinearLayout(themedContext).apply {
            id = R.id.bento_shutter_row
            orientation = android.widget.LinearLayout.HORIZONTAL
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 0
            )
        }
        val photoCard = android.view.View(themedContext).apply {
            id = R.id.photo_view_card
            layoutParams = android.widget.LinearLayout.LayoutParams(100, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val shutterContainer = android.widget.FrameLayout(themedContext).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(
                0,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                1.0f
            )
        }
        val captureBtn = ExpressiveShutterButton(themedContext).apply {
            id = R.id.camera_capture_button
            layoutParams = android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        shutterContainer.addView(captureBtn)

        val rightStack = android.view.View(themedContext).apply {
            id = R.id.bento_right_stack
            layoutParams = android.widget.LinearLayout.LayoutParams(100, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
        }

        shutterRow.addView(photoCard)
        shutterRow.addView(shutterContainer)
        shutterRow.addView(rightStack)
        root.addView(shutterRow)

        CameraBentoDeckView.applyDynamicRowHeights(root)

        val density = themedContext.resources.displayMetrics.density
        val dims = CameraBentoDeckView.getBentoDimensions(themedContext.resources)

        // Shutter row height set according to tier
        assertEquals((dims.shutterRowDp * density).roundToInt(), shutterRow.layoutParams.height)

        // FrameLayout container retains full stretch (height = MATCH_PARENT, weight = 1f)
        val containerLp = shutterContainer.layoutParams as android.widget.LinearLayout.LayoutParams
        assertEquals(android.view.ViewGroup.LayoutParams.MATCH_PARENT, containerLp.height)
        assertEquals(1.0f, containerLp.weight, 0.001f)

        // Bento Tofu Block: capture button fills match_parent x match_parent
        assertEquals(android.view.ViewGroup.LayoutParams.MATCH_PARENT, captureBtn.layoutParams.width)
        assertEquals(android.view.ViewGroup.LayoutParams.MATCH_PARENT, captureBtn.layoutParams.height)

        // Verify button is NOT forced into a small square (e.g. 60dp, 68dp, 72dp)
        assertNotEquals((60 * density).roundToInt(), captureBtn.layoutParams.width)
        assertNotEquals((68 * density).roundToInt(), captureBtn.layoutParams.width)
        assertNotEquals((72 * density).roundToInt(), captureBtn.layoutParams.width)
    }

    @Test
    fun testApplyDynamicRowHeightsInLandscapePreservesCircularShutterButton() {
        // In landscape layout, bottom_island_card does NOT contain bento_shutter_row
        val root = com.google.android.material.card.MaterialCardView(themedContext).apply {
            id = R.id.bottom_island_card
        }
        val circularCaptureBtn = ExpressiveShutterButton(themedContext).apply {
            id = R.id.camera_capture_button
            layoutParams = android.view.ViewGroup.LayoutParams(200, 200)
        }
        root.addView(circularCaptureBtn)

        CameraBentoDeckView.applyDynamicRowHeights(root)

        // Capture button fixed size must be preserved and not overwritten to MATCH_PARENT
        assertEquals(200, circularCaptureBtn.layoutParams.width)
        assertEquals(200, circularCaptureBtn.layoutParams.height)
    }

    @Test
    fun testStyleModeSwitchButtonWithCaptureModes() {
        val button = MaterialButton(themedContext)
        val density = themedContext.resources.displayMetrics.density

        // Normal mode
        CameraBentoDeckView.styleModeSwitchButton(button, top.maary.darkbag.modes.CaptureMode.NORMAL)
        assertEquals(false, button.isSelected)
        assertEquals((14f * density).roundToInt(), button.cornerRadius)
        assertEquals(0, button.strokeWidth)

        // Half-Frame SBS
        CameraBentoDeckView.styleModeSwitchButton(button, top.maary.darkbag.modes.CaptureMode.HALF_FRAME_SBS)
        assertEquals(true, button.isSelected)
        assertEquals((10f * density).roundToInt(), button.cornerRadius)
        assertEquals((1.5f * density).roundToInt(), button.strokeWidth)

        // Half-Frame TB
        CameraBentoDeckView.styleModeSwitchButton(button, top.maary.darkbag.modes.CaptureMode.HALF_FRAME_TB)
        assertEquals(true, button.isSelected)
        assertEquals((10f * density).roundToInt(), button.cornerRadius)
        assertEquals((1.5f * density).roundToInt(), button.strokeWidth)

        // Multi-Camera
        CameraBentoDeckView.styleModeSwitchButton(button, top.maary.darkbag.modes.CaptureMode.MULTI_CAMERA)
        assertEquals(true, button.isSelected)
        assertEquals((10f * density).roundToInt(), button.cornerRadius)
        assertEquals((1.5f * density).roundToInt(), button.strokeWidth)
        CameraBentoDeckView.styleModeSwitchButton(button, top.maary.darkbag.modes.CaptureMode.NORMAL)
        assertEquals(false, button.isSelected)
        assertEquals((14f * density).roundToInt(), button.cornerRadius)
        assertEquals(0, button.strokeWidth)
    }

    @Test
    fun testStyleDeckCardModes() {
        val card = com.google.android.material.card.MaterialCardView(themedContext)

        // Normal mode: surfaceContainer fill, strokeWidth 0dp
        CameraBentoDeckView.styleDeckCard(card, top.maary.darkbag.modes.CaptureMode.NORMAL)
        assertEquals(0, card.strokeWidth)
        assertNotNull(card.cardBackgroundColor)

        // Half-Frame mode: tertiaryContainer fill, strokeWidth 0dp
        CameraBentoDeckView.styleDeckCard(card, top.maary.darkbag.modes.CaptureMode.HALF_FRAME_SBS)
        assertEquals(0, card.strokeWidth)
        assertNotNull(card.cardBackgroundColor)

        // Multi-Camera mode: secondaryContainer fill, strokeWidth 0dp
        CameraBentoDeckView.styleDeckCard(card, top.maary.darkbag.modes.CaptureMode.MULTI_CAMERA)
        assertEquals(0, card.strokeWidth)
        assertNotNull(card.cardBackgroundColor)

        // Verify with BentoTrayCard directly
        val bentoCard = top.maary.darkbag.ui.bento.BentoTrayCard(themedContext)
        CameraBentoDeckView.styleDeckCard(bentoCard, top.maary.darkbag.modes.CaptureMode.NORMAL)
        assertEquals(top.maary.darkbag.ui.bento.BentoContainerRole.SURFACE_CONTAINER, bentoCard.containerRole)
        assertEquals(0, bentoCard.strokeWidth)

        CameraBentoDeckView.styleDeckCard(bentoCard, top.maary.darkbag.modes.CaptureMode.HALF_FRAME_SBS)
        assertEquals(top.maary.darkbag.ui.bento.BentoContainerRole.TERTIARY_CONTAINER, bentoCard.containerRole)

        CameraBentoDeckView.styleDeckCard(bentoCard, top.maary.darkbag.modes.CaptureMode.MULTI_CAMERA)
        assertEquals(top.maary.darkbag.ui.bento.BentoContainerRole.SECONDARY_CONTAINER, bentoCard.containerRole)
    }

    @Test
    fun testRowCSymmetricalMarginBalancing() {
        val root = android.widget.FrameLayout(themedContext)
        val binding = top.maary.darkbag.databinding.CameraUiContainerBinding.inflate(
            android.view.LayoutInflater.from(themedContext),
            root
        )
        val density = themedContext.resources.displayMetrics.density
        val sideSlotPx = (52f * density).roundToInt() + (6f * density).roundToInt()
        val gap6dp = (6f * density).roundToInt()

        // Case 1: Both side buttons visible -> lensControlsCard has marginStart 0, marginEnd gap6dp
        val bothSpec = CameraBentoDeckView.DeckVisibilitySpec(
            tier = top.maary.darkbag.viewmodel.CameraUiTier.CUSTOM,
            showModeSwitch = true,
            showLensControls = true,
            showCameraSwitch = true
        )
        CameraBentoDeckView.applyVisibilitySpec(binding, bothSpec, hasMultipleLenses = true)
        val lpBoth = binding.lensControlsCard.layoutParams as android.view.ViewGroup.MarginLayoutParams
        assertEquals(0, lpBoth.marginStart)
        assertEquals(gap6dp, lpBoth.marginEnd)

        // Case 2: Only mode switch visible -> lensControlsCard has marginStart 0, marginEnd sideSlotPx (centered)
        val modeOnlySpec = CameraBentoDeckView.DeckVisibilitySpec(
            tier = top.maary.darkbag.viewmodel.CameraUiTier.CUSTOM,
            showModeSwitch = true,
            showLensControls = true,
            showCameraSwitch = false
        )
        CameraBentoDeckView.applyVisibilitySpec(binding, modeOnlySpec, hasMultipleLenses = true)
        val lpModeOnly = binding.lensControlsCard.layoutParams as android.view.ViewGroup.MarginLayoutParams
        assertEquals(0, lpModeOnly.marginStart)
        assertEquals(sideSlotPx, lpModeOnly.marginEnd)

        // Case 3: Only camera switch visible -> lensControlsCard has marginStart sideSlotPx, marginEnd gap6dp (centered)
        val camOnlySpec = CameraBentoDeckView.DeckVisibilitySpec(
            tier = top.maary.darkbag.viewmodel.CameraUiTier.CUSTOM,
            showModeSwitch = false,
            showLensControls = true,
            showCameraSwitch = true
        )
        CameraBentoDeckView.applyVisibilitySpec(binding, camOnlySpec, hasMultipleLenses = true)
        val lpCamOnly = binding.lensControlsCard.layoutParams as android.view.ViewGroup.MarginLayoutParams
        assertEquals(sideSlotPx, lpCamOnly.marginStart)
        assertEquals(gap6dp, lpCamOnly.marginEnd)

        // Case 4: Neither side button visible -> lensControlsCard has marginStart 0, marginEnd 0 (centered)
        val noneSpec = CameraBentoDeckView.DeckVisibilitySpec(
            tier = top.maary.darkbag.viewmodel.CameraUiTier.CUSTOM,
            showModeSwitch = false,
            showLensControls = true,
            showCameraSwitch = false
        )
        CameraBentoDeckView.applyVisibilitySpec(binding, noneSpec, hasMultipleLenses = true)
        val lpNone = binding.lensControlsCard.layoutParams as android.view.ViewGroup.MarginLayoutParams
        assertEquals(0, lpNone.marginStart)
        assertEquals(0, lpNone.marginEnd)
    }

    @Test
    fun testStyleFocusPeakingBadge() {
        val button = MaterialButton(themedContext)
        val density = themedContext.resources.displayMetrics.density

        // Inactive (OFF) - Authentic Bento Porcelain Resting Pill
        CameraBentoDeckView.styleFocusPeakingBadge(button, isActive = false)
        assertEquals((13f * density).roundToInt(), button.cornerRadius)
        assertEquals((1f * density).roundToInt(), button.strokeWidth)
        assertEquals(0, button.insetTop)
        assertEquals(0, button.insetBottom)
        assertEquals(4f * density, button.elevation, 0.01f)

        val colorSurface = com.google.android.material.color.MaterialColors.getColor(
            button,
            com.google.android.material.R.attr.colorSurface,
            android.graphics.Color.WHITE
        )
        val colorOnSurface = com.google.android.material.color.MaterialColors.getColor(
            button,
            com.google.android.material.R.attr.colorOnSurface,
            android.graphics.Color.BLACK
        )
        assertEquals(colorSurface, button.backgroundTintList?.defaultColor)
        assertEquals(colorOnSurface, button.textColors.defaultColor)

        // Active (ON) - Dynamic Squircle Morphing with Tertiary Accent
        CameraBentoDeckView.styleFocusPeakingBadge(button, isActive = true)
        assertEquals((9f * density).roundToInt(), button.cornerRadius)
        assertEquals((1.5f * density).roundToInt(), button.strokeWidth)
        assertEquals(6f * density, button.elevation, 0.01f)

        val colorTertiaryContainer = com.google.android.material.color.MaterialColors.getColor(
            button,
            com.google.android.material.R.attr.colorTertiaryContainer,
            android.graphics.Color.GREEN
        )
        val colorOnTertiaryContainer = com.google.android.material.color.MaterialColors.getColor(
            button,
            com.google.android.material.R.attr.colorOnTertiaryContainer,
            android.graphics.Color.WHITE
        )
        assertEquals(colorTertiaryContainer, button.backgroundTintList?.defaultColor)
        assertEquals(colorOnTertiaryContainer, button.textColors.defaultColor)
    }

    @Test
    fun testFocusPeakingBadgeVisibilityInDeckSpec() {
        val root = android.widget.FrameLayout(themedContext)
        val binding = top.maary.darkbag.databinding.CameraUiContainerBinding.inflate(
            android.view.LayoutInflater.from(themedContext),
            root
        )

        // PRO tier: enableFocusPeaking = true -> btnFocusPeakingBadge VISIBLE
        val proSpec = CameraBentoDeckView.DeckVisibilitySpec(
            tier = top.maary.darkbag.viewmodel.CameraUiTier.PRO,
            enableFocusPeaking = true
        )
        CameraBentoDeckView.applyVisibilitySpec(binding, proSpec)
        assertEquals(android.view.View.VISIBLE, binding.btnFocusPeakingBadge?.visibility)

        // FILM tier: enableFocusPeaking = false -> btnFocusPeakingBadge GONE
        val filmSpec = CameraBentoDeckView.DeckVisibilitySpec(
            tier = top.maary.darkbag.viewmodel.CameraUiTier.FILM,
            enableFocusPeaking = false
        )
        CameraBentoDeckView.applyVisibilitySpec(binding, filmSpec)
        assertEquals(android.view.View.GONE, binding.btnFocusPeakingBadge?.visibility)
    }
}
