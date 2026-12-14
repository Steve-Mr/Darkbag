package top.maary.darkbag.viewer.bento

import android.content.Context
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.R
import top.maary.darkbag.databinding.FragmentImageViewerBinding
import top.maary.darkbag.fragments.ImageViewerAdapter
import top.maary.darkbag.models.ImageGroup
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ViewerBentoDeckCoordinatorTest {

    private lateinit var context: Context
    private lateinit var binding: FragmentImageViewerBinding
    private lateinit var coordinator: ViewerBentoDeckCoordinator

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.setTheme(R.style.AppTheme)
        val inflater = LayoutInflater.from(context)
        binding = FragmentImageViewerBinding.inflate(inflater)

        coordinator = ViewerBentoDeckCoordinator(
            binding = binding,
            getAdapter = { null },
            getCurrentItemIndex = { 0 },
            onControlsVisibilityRequested = {},
            onMultiCamCollageRequested = {},
            onOpenExportHubRequested = {},
            onFormatToggleRequested = {},
            onDerivativeCycleRequested = {},
            onMotionLiveToggleRequested = {}
        )
    }

    @Test
    fun testFormatVideoTime() {
        assertEquals("00:00", ViewerBentoDeckCoordinator.formatVideoTime(0L))
        assertEquals("00:09", ViewerBentoDeckCoordinator.formatVideoTime(9500L))
        assertEquals("01:05", ViewerBentoDeckCoordinator.formatVideoTime(65000L))
        assertEquals("10:00", ViewerBentoDeckCoordinator.formatVideoTime(600000L))
    }

    @Test
    fun testLookDotColorsPalette() {
        assertEquals(6, ViewerBentoDeckCoordinator.LOOK_DOT_COLORS.size)
    }

    @Test
    fun testUpdateVideoPlaybackButtonDisplaysPausedTime() {
        coordinator.updateVideoPlaybackButton(isPlaying = false, currentMs = 15000L, totalMs = 60000L)
        val text = binding.btnVideoPlayback.text.toString()
        assertTrue(text.contains("PLAY"))
        assertTrue(text.contains("00:15 / 01:00"))
    }

    @Test
    fun testNegativeCompactToggleAndRawMutex() {
        val density = context.resources.displayMetrics.density
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val group = ImageGroup(
            baseName = "IMG_NEG_001",
            jpgUri = Uri.parse("content://media/external/images/1"),
            dngUri = Uri.parse("content://media/external/images/2"),
            captureTime = 1000L
        )
        val adapter = ImageViewerAdapter(listOf(group), scope, context)
        adapter.setFormatForGroup(group.baseName, ImageViewerAdapter.FORMAT_DNG)

        val coord = ViewerBentoDeckCoordinator(
            binding = binding,
            getAdapter = { adapter },
            getCurrentItemIndex = { 0 },
            onControlsVisibilityRequested = {},
            onMultiCamCollageRequested = {},
            onOpenExportHubRequested = {},
            onFormatToggleRequested = {},
            onDerivativeCycleRequested = {},
            onMotionLiveToggleRequested = {}
        )

        // When negative is active, RAW compact tile must NOT look highlighted even if underlying format is DNG
        coord.updateFormatBentoRow(
            isAdjusted = false,
            isMotionPhotoAutoPlay = false,
            currentCinemaDngFrame = null,
            canShowNegative = true,
            isNegativeActive = true
        )
        assertEquals(View.GONE, binding.viewerFormatRow.visibility)
        assertEquals(View.VISIBLE, binding.btnFormatSwitchCompact.visibility)
        assertEquals(View.VISIBLE, binding.btnNegativeToggleCompact.visibility)
        assertEquals((1f * density).toInt(), binding.btnFormatSwitchCompact.strokeWidth)
        assertEquals((1.5f * density).toInt(), binding.btnNegativeToggleCompact.strokeWidth)
        assertEquals((10f * density).toInt(), binding.btnNegativeToggleCompact.cornerRadius)
        assertTrue(binding.btnNegativeToggleCompact.isEnabled)

        // When adjusted, RAW compact is disabled, while Negative compact stays enabled
        coord.updateFormatBentoRow(
            isAdjusted = true,
            isMotionPhotoAutoPlay = false,
            currentCinemaDngFrame = null,
            canShowNegative = true,
            isNegativeActive = false
        )
        assertFalse(binding.btnFormatSwitchCompact.isEnabled)
        assertTrue(binding.btnNegativeToggleCompact.isEnabled)
        assertEquals((1f * density).toInt(), binding.btnNegativeToggleCompact.strokeWidth)
    }

    @Test
    fun testDerivativeAndNegativePromotesToExpandedFormatRow() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val group = ImageGroup(
            baseName = "IMG_LOOK_NEG",
            jpgUri = Uri.parse("content://media/external/images/1"),
            dngUri = Uri.parse("content://media/external/images/2"),
            derivativeJpgUris = listOf(
                Uri.parse("content://media/external/images/1"),
                Uri.parse("content://media/external/images/3")
            ),
            captureTime = 1000L
        )
        val adapter = ImageViewerAdapter(listOf(group), scope, context)
        val coord = ViewerBentoDeckCoordinator(
            binding = binding,
            getAdapter = { adapter },
            getCurrentItemIndex = { 0 },
            onControlsVisibilityRequested = {},
            onMultiCamCollageRequested = {},
            onOpenExportHubRequested = {},
            onFormatToggleRequested = {},
            onDerivativeCycleRequested = {},
            onMotionLiveToggleRequested = {}
        )

        coord.updateFormatBentoRow(
            isAdjusted = false,
            isMotionPhotoAutoPlay = false,
            currentCinemaDngFrame = null,
            canShowNegative = true,
            isNegativeActive = false
        )
        assertEquals(View.VISIBLE, binding.viewerFormatRow.visibility)
        assertEquals(View.VISIBLE, binding.btnNegativeToggle.visibility)
        assertEquals(View.VISIBLE, binding.btnDerivativeCycle.visibility)
        assertEquals(View.GONE, binding.btnNegativeToggleCompact.visibility)
    }
}
