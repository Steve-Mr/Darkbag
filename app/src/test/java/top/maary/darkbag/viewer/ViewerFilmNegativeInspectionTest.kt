package top.maary.darkbag.viewer

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import top.maary.darkbag.R
import top.maary.darkbag.databinding.FragmentImageViewerBinding
import top.maary.darkbag.fragments.ImageViewerAdapter
import top.maary.darkbag.fragments.ImageViewerFragment
import top.maary.darkbag.fragments.ImageViewerFragmentArgs
import top.maary.darkbag.models.ColorLook
import top.maary.darkbag.models.EditConfig
import top.maary.darkbag.models.FilmRecipe
import top.maary.darkbag.models.FilmStock
import top.maary.darkbag.models.FilmViewMode
import top.maary.darkbag.models.ImageGroup
import top.maary.darkbag.models.withColorLook
import top.maary.darkbag.pipeline.darkroom.model.DarkroomRenderSpec
import top.maary.darkbag.pipeline.darkroom.model.DarkroomSource
import top.maary.darkbag.pipeline.darkroom.model.RenderOutputFormat
import top.maary.darkbag.pipeline.darkroom.sink.BitmapPreviewSink
import top.maary.darkbag.processor.ColorProcessor
import top.maary.darkbag.repository.ImageRepository
import top.maary.darkbag.viewer.bento.ViewerBentoDeckCoordinator
import top.maary.darkbag.viewer.editor.DarkroomEditorUserIntent
import top.maary.darkbag.viewer.strategy.ViewerMediaStrategy

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ViewerFilmNegativeInspectionTest {

    private lateinit var themedContext: Context

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        themedContext = android.view.ContextThemeWrapper(app, R.style.AppTheme)
    }

    class Viewer : ImageViewerFragment() {
        val ui get() = binding
        val editor get() = editorViewModel
        val holder get() = (ui.imagePager.getChildAt(0) as RecyclerView)
            .findViewHolderForAdapterPosition(0) as ImageViewerAdapter.ViewHolder
        val original = EditConfig().withColorLook(ColorLook.ModernFilm(FilmRecipe(stock = FilmStock.WARM)))
        val pending = mutableListOf<CompletableDeferred<Bitmap>>()
        var rendered: EditConfig? = null
        var saved: EditConfig? = null

        override fun loadImages(targetUri: String?, forceRefresh: Boolean) {
            val group = ImageGroup(
                baseName = "film", jpgUri = Uri.parse("content://images/1.jpg"), dngUri = Uri.EMPTY,
                editConfig = original, metadataLoaded = true
            )
            adapter = mediaPreloadDelegate.createViewerAdapter(listOf(group, group.copy(baseName = "second", editConfig = EditConfig())))
            binding.imagePager.adapter = adapter
            binding.imagePager.visibility = View.VISIBLE
            binding.initialLoadingIndicator.visibility = View.GONE
            chromeDelegate.setupActionButtons()
            prepareEditConfig(group)
            updateControlsVisibility()
            mediaStrategy = object : ViewerMediaStrategy by mediaStrategy {
                override suspend fun saveEdit(
                    context: Context, group: ImageGroup, config: EditConfig, isReplacement: Boolean,
                    repository: ImageRepository, cachedBytes1: ByteArray?, cachedBytes2: ByteArray?
                ): Boolean {
                    saved = config
                    return false // Keep the editor open without writing a file.
                }
            }
        }

        override suspend fun renderFilmNegative(group: ImageGroup, config: EditConfig, sink: BitmapPreviewSink): Boolean {
            rendered = config
            val frame = CompletableDeferred<Bitmap>()
            pending += frame
            // Model a native render that still delivers its bitmap after job cancellation.
            val bitmap = withContext(NonCancellable) { frame.await() }
            val spec = DarkroomRenderSpec(DarkroomSource.Single(), config, sink = sink)
            return sink.onBitmapExported(requireContext(), bitmap, spec)
        }

        fun publishAdjustedPreview(bitmap: Bitmap) {
            editor.processIntent(DarkroomEditorUserIntent.UpdateSlider1(1.25f))
            renderEditorState(editor.uiState.value.copy(previewBitmap = bitmap))
        }
    }

    private fun viewer(): Viewer {
        val activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
        activity.setTheme(R.style.AppTheme)
        val viewer = Viewer().apply { arguments = ImageViewerFragmentArgs().toBundle() }
        activity.supportFragmentManager.beginTransaction().add(viewer, "viewer").commitNow()
        val size = View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY)
        viewer.ui.imagePager.measure(size, size)
        viewer.ui.imagePager.layout(0, 0, 600, 600)
        shadowOf(Looper.getMainLooper()).idle()
        return viewer
    }

    private fun bitmap() = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)

    @Test
    fun recipeTap_cancelsPendingRender_andLateResultCannotHideNewLoadingIndicator() {
        val viewer = viewer()
        val ui = viewer.ui
        ui.btnFilmNegative.performClick()
        assertEquals(View.VISIBLE, ui.initialLoadingIndicator.visibility)
        ui.btn3dLut.performClick()
        assertEquals(View.GONE, ui.initialLoadingIndicator.visibility)
        ShadowDialog.getLatestDialog().dismiss()
        ui.btnFilmNegative.performClick()
        val stale = bitmap()
        viewer.pending.first().complete(stale)
        assertTrue(stale.isRecycled)
        assertEquals(View.VISIBLE, ui.initialLoadingIndicator.visibility)
        val negative = bitmap()
        viewer.pending.last().complete(negative)
        assertSame(negative, viewer.holder.manualBitmap)
        assertEquals(FilmViewMode.NEGATIVE, viewer.rendered?.filmRecipe?.viewMode)
        assertEquals(viewer.original, viewer.editor.uiState.value.activeConfig)
        assertFalse(viewer.editor.uiState.value.isAdjusted)
        assertTrue(ui.imagePager.isUserInputEnabled)
        ui.btnLogCurve.performClick()
        assertTrue(negative.isRecycled)
        assertNull(viewer.holder.manualBitmap)
        assertTrue(ui.btnFilmNegative.text.contains(viewer.getString(R.string.viewer_film_positive)))
        ShadowDialog.getLatestDialog().dismiss()
    }

    @Test
    fun adjustedNegative_restoresEditorBitmapBeforeSavingAndEnteringAdjustments() {
        val viewer = viewer()
        val ui = viewer.ui
        val positive = bitmap()
        viewer.publishAdjustedPreview(positive)
        val edited = viewer.original.copy(exposure = 1.25f)
        ui.btnFilmNegative.performClick()
        val negative = bitmap()
        viewer.pending.last().complete(negative)
        assertSame(negative, viewer.holder.manualBitmap)
        assertEquals(1.25f, viewer.rendered!!.exposure, 0f)
        ui.btnActionMain.performClick()
        assertEquals(edited, viewer.saved)
        assertTrue(negative.isRecycled)
        assertSame(positive, viewer.holder.manualBitmap)
        assertFalse(viewer.holder.ownsManualBitmap)
        ui.btnFilmNegative.performClick()
        viewer.pending.last().complete(bitmap())
        ui.btnAdjustTofu.performClick()
        assertSame(positive, viewer.holder.manualBitmap)
        assertFalse(positive.isRecycled)
        assertTrue(viewer.editor.uiState.value.isAdjusted)
        assertEquals(edited, viewer.editor.uiState.value.activeConfig)
    }

    @Test
    fun pageChange_discardsLateNegativeAndPreviousRawCache() {
        val viewer = viewer()
        viewer.editor.processIntent(DarkroomEditorUserIntent.SetDngBytes(byteArrayOf(1), byteArrayOf(2)))
        viewer.ui.btnFilmNegative.performClick()
        viewer.ui.imagePager.setCurrentItem(1, false)
        val stale = bitmap()
        viewer.pending.single().complete(stale)
        assertTrue(stale.isRecycled)
        assertEquals(View.GONE, viewer.ui.initialLoadingIndicator.visibility)
        assertEquals(View.GONE, viewer.ui.btnFilmNegative.visibility)
        assertEquals(EditConfig(), viewer.editor.uiState.value.activeConfig)
        assertEquals(null to null, viewer.editor.getCachedDngBytes())
        assertFalse(viewer.editor.uiState.value.isAdjusted)
    }

    @Test
    fun successiveLookChanges_refreshFilmAvailabilityEvenWhenAlreadyAdjusted() {
        val viewer = viewer()
        viewer.publishAdjustedPreview(bitmap())
        viewer.ui.btnFilmNegative.performClick()
        val negative = bitmap()
        viewer.pending.single().complete(negative)
        viewer.editor.processIntent(DarkroomEditorUserIntent.SetColorLook(ColorLook.Standard()))
        assertTrue(negative.isRecycled)
        assertEquals(View.GONE, viewer.ui.btnFilmNegative.visibility)
        viewer.editor.processIntent(DarkroomEditorUserIntent.SetColorLook(ColorLook.ModernFilm()))
        assertEquals(View.VISIBLE, viewer.ui.btnFilmNegative.visibility)
        assertTrue(viewer.ui.btnFilmNegative.text.contains(viewer.getString(R.string.viewer_film_positive)))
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
