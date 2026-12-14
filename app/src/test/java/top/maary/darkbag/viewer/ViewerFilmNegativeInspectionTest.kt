package top.maary.darkbag.viewer

import android.content.Context
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.R
import top.maary.darkbag.databinding.FragmentImageViewerBinding
import top.maary.darkbag.fragments.ImageViewerAdapter
import top.maary.darkbag.models.EditConfig
import top.maary.darkbag.models.FilmRecipe
import top.maary.darkbag.models.FilmStock
import top.maary.darkbag.models.FilmViewMode
import top.maary.darkbag.models.ImageGroup
import top.maary.darkbag.pipeline.darkroom.model.DarkroomRenderSpec
import top.maary.darkbag.pipeline.darkroom.model.RenderOutputFormat
import top.maary.darkbag.pipeline.darkroom.sink.BitmapPreviewSink
import top.maary.darkbag.processor.ColorProcessor
import top.maary.darkbag.viewer.bento.ViewerBentoDeckCoordinator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ViewerFilmNegativeInspectionTest {

    private lateinit var themedContext: Context

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        themedContext = android.view.ContextThemeWrapper(app, R.style.AppTheme)
    }

    @Test
    fun fromImageGroup_propagatesUseGpuFlag() {
        val group = ImageGroup(
            baseName = "DBAG_TEST",
            jpgUri = Uri.parse("content://media/external/images/media/1"),
            dngUri = Uri.parse("content://media/external/images/media/2")
        )
        val spec = DarkroomRenderSpec.fromImageGroup(
            context = themedContext,
            group = group,
            editConfig = EditConfig(),
            sink = BitmapPreviewSink(),
            outputFormat = RenderOutputFormat.BITMAP,
            downsampleFactor = 0,
            useGpu = true
        )
        assertTrue(spec.useGpu)
    }

    @Test
    fun updateFormatBentoRow_readOnlyNegativeInspectionKeepsFormatSwitchEnabledAndHighlightsNegative() {
        val binding = FragmentImageViewerBinding.inflate(
            LayoutInflater.from(themedContext),
            FrameLayout(themedContext),
            false
        )
        val filmPositiveConfig = EditConfig(
            colorEngineMode = ColorProcessor.COLOR_ENGINE_C41_FILM,
            filmRecipe = FilmRecipe(stock = FilmStock.STANDARD, viewMode = FilmViewMode.POSITIVE)
        )
        val group = ImageGroup(
            baseName = "DBAG_FILM",
            jpgUri = Uri.parse("content://media/external/images/media/10"),
            dngUri = Uri.parse("content://media/external/images/media/11"),
            editConfig = filmPositiveConfig
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val adapter = ImageViewerAdapter(listOf(group), scope, themedContext)
        val coordinator = ViewerBentoDeckCoordinator(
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

        coordinator.updateFormatBentoRow(
            isAdjusted = false,
            isMotionPhotoAutoPlay = false,
            currentCinemaDngFrame = null,
            activeEditConfig = filmPositiveConfig,
            isViewingFilmNegative = true
        )

        assertEquals(View.VISIBLE, binding.btnFilmNegative.visibility)
        assertTrue(binding.btnFilmNegative.text.toString().contains(themedContext.getString(R.string.viewer_film_negative)))
        assertTrue(binding.btnFormatSwitch.isEnabled)
    }
}
