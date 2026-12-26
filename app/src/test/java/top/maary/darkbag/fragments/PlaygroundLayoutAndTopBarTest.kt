package top.maary.darkbag.fragments

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.recyclerview.widget.StaggeredGridLayoutManager
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.loadingindicator.LoadingIndicator
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.R
import top.maary.darkbag.databinding.FragmentDarkroomGalleryBinding
import top.maary.darkbag.databinding.FragmentImageViewerBinding
import top.maary.darkbag.databinding.FragmentPlaygroundGalleryBinding
import top.maary.darkbag.databinding.FragmentSettingsBinding
import top.maary.darkbag.databinding.ItemPlaygroundImageBinding
import top.maary.darkbag.databinding.LayoutExportProgressDialogBinding
import top.maary.darkbag.models.PlaygroundItem
import top.maary.darkbag.ui.bento.BentoContainerRole
import top.maary.darkbag.ui.bento.BentoTrayCard
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PlaygroundLayoutAndTopBarTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.setTheme(R.style.AppTheme)
    }

    @Test
    fun testTopBarConstraintLayoutRightAlignmentWhenGalleryPillGone() {
        val binding = FragmentImageViewerBinding.inflate(LayoutInflater.from(context))

        val topBarCard = binding.topBarContainer
        assertNotNull(topBarCard)

        val innerLayout = topBarCard.getChildAt(0)
        assertTrue("Top bar inner layout must be ConstraintLayout", innerLayout is ConstraintLayout)

        val btnBack = binding.btnBack
        val btnGalleryPill = binding.btnGalleryPill
        val splitAction = binding.splitAction

        val backParams = btnBack.layoutParams as ConstraintLayout.LayoutParams
        val pillParams = btnGalleryPill.layoutParams as ConstraintLayout.LayoutParams
        val actionParams = splitAction.layoutParams as ConstraintLayout.LayoutParams

        // Verify start/end anchor constraints (3-piece Bento top bar: Back — Pill — SplitAction)
        assertEquals(ConstraintLayout.LayoutParams.PARENT_ID, backParams.startToStart)
        assertEquals(ConstraintLayout.LayoutParams.PARENT_ID, actionParams.endToEnd)

        assertEquals(btnBack.id, pillParams.startToEnd)
        assertEquals(splitAction.id, pillParams.endToStart)

        // Simulate PlaygroundViewerFragment where isGallerySupported = false -> btnGalleryPill is GONE
        btnGalleryPill.visibility = View.GONE
        assertEquals(View.GONE, btnGalleryPill.visibility)

        // In ConstraintLayout, hiding btnGalleryPill does not affect splitAction
        assertEquals(ConstraintLayout.LayoutParams.PARENT_ID, actionParams.endToEnd)
    }

    @Test
    fun testPlaygroundDynamicAspectRatioLayoutParams() {
        val binding = ItemPlaygroundImageBinding.inflate(LayoutInflater.from(context))
        val imageView = binding.imageViewThumbnail

        // Landscape ratio: 4000:3000
        val landscapeRatio = "4000:3000"
        val landscapeItem = PlaygroundItem.Single(File("/fake/landscape.dng"), aspectRatio = landscapeRatio)
        assertEquals(landscapeRatio, landscapeItem.aspectRatio)

        val layoutParams = imageView.layoutParams as ConstraintLayout.LayoutParams
        layoutParams.dimensionRatio = landscapeItem.aspectRatio
        layoutParams.height = 0
        imageView.layoutParams = layoutParams

        assertEquals("4000:3000", (imageView.layoutParams as ConstraintLayout.LayoutParams).dimensionRatio)
        assertEquals(0, (imageView.layoutParams as ConstraintLayout.LayoutParams).height)

        // Portrait ratio: 3000:4000
        val portraitRatio = "3000:4000"
        val portraitItem = PlaygroundItem.Single(File("/fake/portrait.dng"), aspectRatio = portraitRatio)
        assertEquals(portraitRatio, portraitItem.aspectRatio)

        layoutParams.dimensionRatio = portraitItem.aspectRatio
        layoutParams.height = 0
        imageView.layoutParams = layoutParams

        assertEquals("3000:4000", (imageView.layoutParams as ConstraintLayout.LayoutParams).dimensionRatio)
        assertEquals(0, (imageView.layoutParams as ConstraintLayout.LayoutParams).height)

        // Fallback null ratio: wrap content
        val fallbackItem = PlaygroundItem.Single(File("/fake/fallback.dng"), aspectRatio = null)
        assertNull(fallbackItem.aspectRatio)

        layoutParams.dimensionRatio = null
        layoutParams.height = ConstraintLayout.LayoutParams.WRAP_CONTENT
        imageView.layoutParams = layoutParams

        assertNull((imageView.layoutParams as ConstraintLayout.LayoutParams).dimensionRatio)
        assertEquals(ConstraintLayout.LayoutParams.WRAP_CONTENT, (imageView.layoutParams as ConstraintLayout.LayoutParams).height)
    }

    @Test
    fun testPlaygroundStaggeredGridSpanCount() {
        val portraitConfig = Configuration().apply { orientation = Configuration.ORIENTATION_PORTRAIT }
        val landscapeConfig = Configuration().apply { orientation = Configuration.ORIENTATION_LANDSCAPE }

        val portraitSpanCount = if (portraitConfig.orientation == Configuration.ORIENTATION_LANDSCAPE) 3 else 2
        val landscapeSpanCount = if (landscapeConfig.orientation == Configuration.ORIENTATION_LANDSCAPE) 3 else 2

        assertEquals(2, portraitSpanCount)
        assertEquals(3, landscapeSpanCount)

        val layoutManager = StaggeredGridLayoutManager(portraitSpanCount, StaggeredGridLayoutManager.VERTICAL).apply {
            gapStrategy = StaggeredGridLayoutManager.GAP_HANDLING_NONE
        }
        assertEquals(2, layoutManager.spanCount)
        assertEquals(StaggeredGridLayoutManager.GAP_HANDLING_NONE, layoutManager.gapStrategy)
    }

    @Test
    fun testPlaygroundGalleryBentoParity() {
        val binding = FragmentPlaygroundGalleryBinding.inflate(LayoutInflater.from(context))

        // Top bento card
        assertNotNull(binding.playgroundTopBentoCard)
        assertEquals(BentoTrayCard::class.java, binding.playgroundTopBentoCard.javaClass)
        val topTray = binding.playgroundTopBentoCard
        assertEquals(BentoContainerRole.SURFACE_CONTAINER, topTray.containerRole)

        // Bottom bento dock
        assertNotNull(binding.playgroundBentoDock)
        assertEquals(BentoTrayCard::class.java, binding.playgroundBentoDock.javaClass)
        val dockTray = binding.playgroundBentoDock
        assertEquals(BentoContainerRole.SURFACE_CONTAINER, dockTray.containerRole)

        // Test dynamic mode reactivity
        dockTray.setContainerRole(BentoContainerRole.SECONDARY_CONTAINER, animated = false)
        assertEquals(BentoContainerRole.SECONDARY_CONTAINER, dockTray.containerRole)

        // Verify all required buttons and text views
        assertNotNull(binding.btnPlaygroundBack)
        assertNotNull(binding.tvPlaygroundTitle)
        assertNotNull(binding.tvPlaygroundSubtitle)
        assertNotNull(binding.btnPlaygroundSelectAll)
        assertNotNull(binding.btnPlaygroundCamera)
        assertNotNull(binding.btnPlaygroundSettings)
        assertNotNull(binding.recyclerView)
        assertNotNull(binding.emptyStateText)
        assertNotNull(binding.playgroundLoadingIndicator)
        assertNotNull(binding.fabAdd)
        assertNotNull(binding.btnMerge)
        assertNotNull(binding.btnDisband)
        assertNotNull(binding.btnExport)
        assertNotNull(binding.btnDelete)
    }

    @Test
    fun testImageViewerBentoDeckAndAdjustmentIslandParity() {
        val binding = FragmentImageViewerBinding.inflate(LayoutInflater.from(context))

        // Bottom modular bento deck
        assertNotNull(binding.viewerBentoDeck)
        assertEquals(BentoTrayCard::class.java, binding.viewerBentoDeck.javaClass)
        val viewerDeck = binding.viewerBentoDeck
        assertEquals(BentoContainerRole.SURFACE_CONTAINER_HIGH, viewerDeck.containerRole)

        // Test dynamic mode reactivity (Half-frame -> Tertiary, Multi-camera -> Secondary, Normal -> SurfaceContainerHigh)
        viewerDeck.setContainerRole(BentoContainerRole.TERTIARY_CONTAINER, animated = false)
        assertEquals(BentoContainerRole.TERTIARY_CONTAINER, viewerDeck.containerRole)

        viewerDeck.setContainerRole(BentoContainerRole.SECONDARY_CONTAINER, animated = false)
        assertEquals(BentoContainerRole.SECONDARY_CONTAINER, viewerDeck.containerRole)

        viewerDeck.setContainerRole(BentoContainerRole.SURFACE_CONTAINER_HIGH, animated = false)
        assertEquals(BentoContainerRole.SURFACE_CONTAINER_HIGH, viewerDeck.containerRole)

        // Adjustment island
        assertNotNull(binding.adjustmentIsland)
        assertEquals(BentoTrayCard::class.java, binding.adjustmentIsland.javaClass)
        assertEquals(BentoContainerRole.SURFACE_CONTAINER_HIGH, binding.adjustmentIsland.containerRole)

        // Gallery bottom bar (in decoupled DarkroomGallery layout)
        val galleryBinding = FragmentDarkroomGalleryBinding.inflate(LayoutInflater.from(context))
        assertNotNull(galleryBinding.galleryBottomBar)
        assertEquals(BentoTrayCard::class.java, galleryBinding.galleryBottomBar.javaClass)
    }

    @Test
    fun testPlaygroundTopBarCameraEntry() {
        val binding = FragmentPlaygroundGalleryBinding.inflate(LayoutInflater.from(context))
        assertEquals(View.GONE, binding.btnPlaygroundSelectAll.visibility)
        assertEquals(View.VISIBLE, binding.btnPlaygroundCamera.visibility)
        assertNotNull(binding.btnPlaygroundCamera.icon)
    }

    @Test
    fun testDarkroomGalleryInsetsSetup() {
        val galleryBinding = FragmentDarkroomGalleryBinding.inflate(LayoutInflater.from(context))
        assertNotNull(galleryBinding.galleryHeaderCard)
        assertNotNull(galleryBinding.galleryRecyclerView)
        assertNotNull(galleryBinding.galleryBottomBar)
    }

    @Test
    fun testInlineLoadingIndicatorsAreUncontainedAndFitBounds() {
        val inflater = LayoutInflater.from(context)

        fun dp(value: Int): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()

        fun assertUncontainedSized(indicator: LoadingIndicator, expectedContainerDp: Int, expectedIndicatorDp: Int) {
            assertEquals(Color.TRANSPARENT, indicator.containerColor)
            assertEquals(dp(expectedContainerDp), indicator.containerWidth)
            assertEquals(dp(expectedContainerDp), indicator.containerHeight)
            assertEquals(dp(expectedIndicatorDp), indicator.indicatorSize)
            assertTrue(indicator.indicatorSize <= indicator.containerWidth)
        }

        val galleryBinding = FragmentDarkroomGalleryBinding.inflate(inflater)
        assertUncontainedSized(galleryBinding.galleryLoadingProgress, 36, 28)
        assertUncontainedSized(galleryBinding.galleryDeletingProgress, 36, 28)

        val playgroundBinding = FragmentPlaygroundGalleryBinding.inflate(inflater)
        assertUncontainedSized(playgroundBinding.playgroundLoadingProgress, 36, 28)

        val exportBinding = LayoutExportProgressDialogBinding.inflate(inflater)
        assertUncontainedSized(exportBinding.exportLoadingIndicator, 36, 28)

        val settingsBinding = FragmentSettingsBinding.inflate(inflater)
        assertUncontainedSized(settingsBinding.cacheClearingIndicator, 24, 20)

        // Verify the Contained variant still resolves a non-transparent containerColor for camera overlay use
        val containedAttrs = context.obtainStyledAttributes(
            R.style.Widget_Darkbag_Bento_LoadingIndicator_Contained,
            intArrayOf(com.google.android.material.R.attr.containerColor)
        )
        try {
            val containedColor = containedAttrs.getColor(0, Color.TRANSPARENT)
            assertNotEquals(Color.TRANSPARENT, containedColor)
        } finally {
            containedAttrs.recycle()
        }
    }
}
