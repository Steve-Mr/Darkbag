package top.maary.darkbag.viewer.editor

import android.content.Context
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import top.maary.darkbag.R
import top.maary.darkbag.databinding.FragmentImageViewerBinding
import top.maary.darkbag.models.ColorLook
import top.maary.darkbag.models.EditConfig
import top.maary.darkbag.models.FilmStock
import top.maary.darkbag.models.ImageGroup

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DarkroomEditorPanelDelegateTest {

    private lateinit var context: Context
    private lateinit var binding: FragmentImageViewerBinding
    private lateinit var viewModel: DarkroomEditorViewModel
    private lateinit var delegate: DarkroomEditorPanelDelegate

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.setTheme(R.style.AppTheme)
        val inflater = LayoutInflater.from(context)
        binding = FragmentImageViewerBinding.inflate(inflater)
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        viewModel = DarkroomEditorViewModel(app)
        val scope = CoroutineScope(Dispatchers.Unconfined)

        delegate = DarkroomEditorPanelDelegate(
            binding = binding,
            viewModel = viewModel,
            layoutInflater = inflater,
            lifecycleScope = scope,
            ensureDngBytesLoaded = {},
            onMarkAdjusted = {},
            onViewportPaddingRequested = {},
            onEditStateChanged = { _, _ -> },
            onBackPressedCallbackStateChanged = {}
        )
    }

    @Test
    fun rawVideoMenuShowsFilmAlongsideEverydayAndCinemaDng() {
        val group = ImageGroup(baseName = "clip")
        fun checkMenu(source: ImageGroup, filmVisibility: Int) {
            delegate.showLutMenu(source)
            val dialog = ShadowDialog.getLatestDialog()
            try {
                val root = dialog.window!!.decorView
                val looksTab = root.findViewWithTag<View>(R.string.recipe_category_looks)
                val logTab = root.findViewWithTag<View>(R.string.recipe_mode_log_lut)
                logTab.performClick()
                assertFalse(root.findViewWithTag<View>(ColorLook.Everyday).isShown)
                looksTab.performClick()
                assertTrue(root.findViewWithTag<View>(ColorLook.Everyday).isShown)
                assertEquals(filmVisibility == View.VISIBLE, root.findViewWithTag<View>(FilmStock.STANDARD).isShown)
                assertEquals(filmVisibility == View.VISIBLE, root.findViewWithTag<View>(R.string.recipe_more_styles).isShown)
            } finally {
                dialog.dismiss()
            }
        }
        checkMenu(group.copy(isRawVideo = true), View.VISIBLE)
        checkMenu(group.copy(rawVideoUri = Uri.parse("content://clips/1.rawvid")), View.VISIBLE)
        checkMenu(group.copy(isCinemaDng = true, cinemaDngFirstFrameUri = Uri.parse("content://clips/1.dng")), View.VISIBLE)
        assertFalse(viewModel.uiState.value.isAdjusted)
    }

    @Test
    fun testDismissPillPopupWhenHiddenReturnsFalse() {
        binding.lutListContainer.visibility = View.GONE
        assertFalse(delegate.dismissPillPopup())
    }

    @Test
    fun testDismissPillPopupWhenVisibleHidesAndReturnsTrue() {
        binding.lutListContainer.visibility = View.VISIBLE
        binding.touchOverlay.visibility = View.VISIBLE

        assertTrue(delegate.dismissPillPopup())
        assertEquals(View.GONE, binding.lutListContainer.visibility)
        assertEquals(View.GONE, binding.touchOverlay.visibility)
    }

    @Test
    fun testUpdateEffectsButtons() {
        val colorOnSurface = com.google.android.material.color.MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorOnSurface, 0
        )
        val colorSurface = com.google.android.material.color.MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorSurface, 0
        )
        val restingConfig = EditConfig(showTimestamp = false, flareType = -1, isSwapped = false)
        delegate.updateEffectsButtons(restingConfig, isTB = false)

        // Inactive tiles must use theme-aware colorOnSurface ink on porcelain colorSurface (never invisible white)
        listOf(binding.btnTimestamp, binding.btnFlare, binding.btnSwap).forEach { btn ->
            assertFalse(btn.isSelected)
            assertEquals(0, btn.strokeWidth)
            assertEquals(colorSurface, btn.backgroundTintList?.defaultColor)
            assertEquals(colorOnSurface, btn.iconTint?.defaultColor)
        }

        val activeConfig = EditConfig(
            showTimestamp = true,
            flareType = 1,
            isSwapped = true
        )
        delegate.updateEffectsButtons(activeConfig, isTB = true)

        assertTrue(binding.btnTimestamp.text.contains("DATE"))
        assertTrue(binding.btnFlare.text.contains("FLARE"))
        assertTrue(binding.btnSwap.text.contains("SWAP"))
        listOf(binding.btnTimestamp, binding.btnFlare, binding.btnSwap).forEach { btn ->
            assertTrue(btn.isSelected)
            assertTrue(btn.strokeWidth > 0)
        }
    }

    @Test
    fun testRenderKeepsLegacyFullScreenOverlaysGoneAndForwardsHalfFrameOverlayState() {
        var overlayArgs: Triple<Boolean, Boolean, Int>? = null
        var recipeClicked = false
        val wiredDelegate = DarkroomEditorPanelDelegate(
            binding = binding,
            viewModel = viewModel,
            layoutInflater = LayoutInflater.from(context),
            lifecycleScope = CoroutineScope(Dispatchers.Unconfined),
            ensureDngBytesLoaded = {},
            onMarkAdjusted = {},
            onViewportPaddingRequested = {},
            onEditStateChanged = { _, _ -> },
            onBackPressedCallbackStateChanged = {},
            onShowRecipeMenu = { recipeClicked = true },
            onHalfFrameOverlayChanged = { active, isTb, idx ->
                overlayArgs = Triple(active, isTb, idx)
            }
        )
        wiredDelegate.setup()

        wiredDelegate.render(
            DarkroomEditorUiState(
                isEditing = true,
                isHalfFrame = true,
                selectedHalfFrameIndex = 1,
                activeConfig = EditConfig(hfLayout = "TB")
            )
        )

        assertEquals(View.GONE, binding.hfSelection1.visibility)
        assertEquals(View.GONE, binding.hfSelection2.visibility)
        assertEquals(Triple(true, true, 1), overlayArgs)

        binding.btnEditRecipe.performClick()
        assertTrue(recipeClicked)
    }

    @Test
    fun testControllerDoubleTapResetAndConnectedTabsParity() {
        val controller = DarkroomEditorController(
            binding = binding,
            viewModel = viewModel,
            onViewportPaddingRequested = {},
            onEditStateChanged = { _, _ -> }
        )
        controller.setup()

        assertNotNull(binding.groupEditTabs)
        assertNotNull(binding.btnBack.contentDescription)

        // Exposure/Contrast default to 0f on tab 0
        viewModel.processIntent(DarkroomEditorUserIntent.SelectTab(0))
        viewModel.processIntent(DarkroomEditorUserIntent.UpdateSlider1(1.5f))
        controller.resetSliderToDefault(1)
        assertEquals(0.0f, viewModel.uiState.value.slider1Value, 0.001f)

        // Film Grain defaults to 1.0f on tab 5
        viewModel.processIntent(DarkroomEditorUserIntent.SelectTab(5))
        viewModel.processIntent(DarkroomEditorUserIntent.UpdateSlider1(0.4f))
        controller.resetSliderToDefault(1)
        assertEquals(1.0f, viewModel.uiState.value.slider1Value, 0.001f)
    }
}
