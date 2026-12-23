package top.maary.darkbag.camera.delegate

import android.content.res.Configuration
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.ConstraintSet
import kotlin.math.roundToInt
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.repository.SettingsRepository
import top.maary.darkbag.ui.CameraBentoDeckView

/**
 * Manages viewfinder preview overlays:
 * - Shutter blackout blink effect
 * - Processing indicator animations
 * - Half-frame viewfinder split guide and advance animations
 */
class CameraOverlayController(
    private val env: CameraEnvironmentHost,
    private val ui: CameraUiHost,
    private val coordinator: CameraCoordinatorHost
) {
    fun showShutterBlackout() {
        val vfBinding = ui.fragmentCameraBinding ?: return
        val blackout = vfBinding.viewFinderBlackout
        val vf = vfBinding.viewFinder

        val applyBlackout = Runnable {
            // Sync translation and scaling with the ViewFinder to ensure full coverage in Half-frame mode
            blackout.translationX = vf.translationX
            blackout.translationY = vf.translationY
            blackout.scaleX = vf.scaleX
            blackout.scaleY = vf.scaleY
            blackout.elevation = vf.elevation + 4f

            blackout.animate().cancel()
            blackout.alpha = 0.85f
            blackout.visibility = View.VISIBLE
            blackout.animate()
                .alpha(0f)
                .setDuration(60L)
                .withEndAction {
                    blackout.visibility = View.INVISIBLE
                }
                .start()
        }

        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            applyBlackout.run()
        } else {
            vf.post(applyBlackout)
        }
    }

    fun updateProcessingAnimationUi() {
        val processing = env.runtimeState.isProcessing
        val shouldHide = (coordinator.activeCoordinator?.shouldHideGalleryThumbnail() == true)
        if (processing) {
            ui.cameraUiContainerBinding?.processingProgress?.visibility = View.VISIBLE
            ui.cameraUiContainerBinding?.photoViewContainer?.visibility = View.VISIBLE
            if (shouldHide) {
                ui.cameraUiContainerBinding?.photoViewButton?.visibility = View.INVISIBLE
            }
        } else {
            ui.cameraUiContainerBinding?.processingProgress?.visibility = View.GONE
            if (!shouldHide) {
                ui.cameraUiContainerBinding?.photoViewButton?.visibility = View.VISIBLE
                ui.cameraUiContainerBinding?.photoViewButton?.alpha = 1f
            }
        }
    }

    fun showProcessingAnimation() {
        ui.cameraUiContainerBinding?.processingProgress?.visibility = View.VISIBLE
        ui.cameraUiContainerBinding?.photoViewContainer?.visibility = View.VISIBLE
    }

    fun hideProcessingAnimation() {
        updateProcessingAnimationUi()
    }

    /** Pins the viewfinder container between the top controls and the bottom island (portrait) or the docked island (landscape). */
    fun updateViewFinderConstraints() {
        val uiBinding = ui.cameraUiContainerBinding ?: return
        val vfBinding = ui.fragmentCameraBinding ?: return
        val root = vfBinding.root
        val bottomIsland = uiBinding.bottomIslandCard
        val topControls = uiBinding.topRightControls

        val set = ConstraintSet().apply { clone(root) }
        val containerId = vfBinding.viewFinderContainer.id
        val bottomIslandId = bottomIsland.id
        val res = env.hostContext.resources
        val marginH = (10 * res.displayMetrics.density).roundToInt()
        val marginV = (6 * res.displayMetrics.density).roundToInt()
        val isPortrait = res.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        val parent = ConstraintSet.PARENT_ID

        set.connect(containerId, ConstraintSet.START, parent, ConstraintSet.START, marginH)
        set.constrainWidth(containerId, ConstraintSet.MATCH_CONSTRAINT)
        set.constrainHeight(containerId, ConstraintSet.MATCH_CONSTRAINT)
        set.setDimensionRatio(containerId, if (isPortrait) "3:4" else "4:3")
        set.constrainedWidth(containerId, true)
        set.constrainedHeight(containerId, true)
        if (isPortrait) {
            set.connect(containerId, ConstraintSet.END, parent, ConstraintSet.END, marginH)
            set.connect(containerId, ConstraintSet.TOP, topControls.id, ConstraintSet.BOTTOM, marginV)
            set.connect(containerId, ConstraintSet.BOTTOM, bottomIslandId, ConstraintSet.TOP, marginV)
            set.setVerticalBias(containerId, 0.5f)
        } else {
            // Landscape: bottom_island_card is docked to the right edge
            set.connect(containerId, ConstraintSet.END, bottomIslandId, ConstraintSet.START, marginH)
            set.connect(containerId, ConstraintSet.TOP, parent, ConstraintSet.TOP, marginV)
            set.connect(containerId, ConstraintSet.BOTTOM, parent, ConstraintSet.BOTTOM, marginV)
            set.setHorizontalBias(containerId, 0.5f)
        }
        set.applyTo(root)
        vfBinding.viewFinderContainer.clipToOutline = true
        vfBinding.viewFinderStage.clipToOutline = true
    }

    fun syncViewFinderAspectRatio(isPortraitBounds: Boolean) {
        val ratio = if (isPortraitBounds) "3:4" else "4:3"
        val viewFinder = ui.fragmentCameraBinding?.viewFinder
        val viewFinderContainer = ui.fragmentCameraBinding?.viewFinderContainer
        (viewFinderContainer?.layoutParams as? ConstraintLayout.LayoutParams)?.let { lp ->
            if (lp.dimensionRatio != ratio) {
                lp.dimensionRatio = ratio
                viewFinderContainer.layoutParams = lp
            }
        }
        if (isPortraitBounds) {
            viewFinder?.setAspectRatio(3, 4)
        } else {
            viewFinder?.setAspectRatio(4, 3)
        }
    }

    fun onViewFinderLayoutChanged() {
        if (coordinator.effectiveCaptureMode.isHalfFrame && !env.runtimeState.isHalfFrameUiAnimating) {
            updateHalfFrameUI()
        }
    }

    fun updateHalfFrameUI(animate: Boolean = false) {
        val uiBinding = ui.cameraUiContainerBinding ?: return
        val vfBinding = ui.fragmentCameraBinding ?: return
        val settingsRepository = SettingsRepository.getInstance(env.hostContext)

        // Post all updates to the viewfinder to avoid requestLayout() during layout pass
        vfBinding.viewFinder.post {
            val state = env.runtimeState
            val isEnabled = coordinator.activeCoordinator?.mode?.isHalfFrame == true
            coordinator.readScopedHalfFrameState()
            val step = coordinator.halfFrameStep
            env.cameraViewModel.setHalfFrameStep(step)
            uiBinding.cameraCaptureButton.setHalfFrameState(isEnabled, step)
            if (isEnabled && step == 1) {
                state.pendingVfSnapshot?.let { snap ->
                    uiBinding.cameraCaptureButton.setHalfFramePreviewBitmap(snap)
                }
            } else {
                uiBinding.cameraCaptureButton.setHalfFramePreviewBitmap(null)
            }
            uiBinding.bottomIslandCard.let { card ->
                CameraBentoDeckView.styleDeckCard(
                    card,
                    coordinator.activeCoordinator?.mode ?: coordinator.effectiveCaptureMode
                )
            }

            val gapView = vfBinding.halfFrameGapIndicator
            val snapshotView = vfBinding.halfFrameSnapshot
            val edgeTopView = vfBinding.halfFrameFilmEdgeTop
            val edgeBottomView = vfBinding.halfFrameFilmEdgeBottom

            // Clear the 32dp bottom film sprocket strip in portrait Half-Frame mode
            val isPortrait = env.hostContext.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
            if (isPortrait) {
                val targetBottom = ((if (isEnabled) 38f else 10f) * env.hostContext.resources.displayMetrics.density).roundToInt()
                (uiBinding.presetPillGroup.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { lp ->
                    if (lp.bottomMargin != targetBottom) {
                        lp.bottomMargin = targetBottom
                        uiBinding.presetPillGroup.layoutParams = lp
                    }
                }
                (uiBinding.compositionPillGroup.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { lp ->
                    if (lp.bottomMargin != targetBottom) {
                        lp.bottomMargin = targetBottom
                        uiBinding.compositionPillGroup.layoutParams = lp
                    }
                }
            }

            if (!isEnabled) {
                state.isHalfFrameUiAnimating = false
                if (uiBinding.tvHalfFrameStep?.visibility != View.GONE) {
                    uiBinding.tvHalfFrameStep?.visibility = View.GONE
                }
                if (gapView.visibility != View.GONE) gapView.visibility = View.GONE
                if (snapshotView.visibility != View.GONE) snapshotView.visibility = View.GONE
                if (edgeTopView.visibility != View.GONE) edgeTopView.visibility = View.GONE
                if (edgeBottomView.visibility != View.GONE) edgeBottomView.visibility = View.GONE

                vfBinding.viewFinder.animate().cancel()
                vfBinding.viewFinder.alpha = 1f
                vfBinding.viewFinder.scaleX = 1f
                vfBinding.viewFinder.scaleY = 1f
                vfBinding.viewFinder.translationX = 0f
                vfBinding.viewFinder.translationY = 0f

                vfBinding.compositionOverlayView.scaleX = 1f
                vfBinding.compositionOverlayView.scaleY = 1f
                vfBinding.compositionOverlayView.translationX = 0f
                vfBinding.compositionOverlayView.translationY = 0f

                ui.refreshThumbnailVisibility()

                return@post
            }

            // Enabled path: Half-Frame step is visually represented by the Left/Right split inside ExpressiveShutterButton
            uiBinding.tvHalfFrameStep?.visibility = View.GONE
            val stepText = if (step == 0) "1/2" else "2/2"
            if (uiBinding.tvHalfFrameStep?.text != stepText) {
                uiBinding.tvHalfFrameStep?.text = stepText
            }

            // Hide thumbnail button during processing of Shot 1 and throughout Shot 2
            if (step == 1) {
                uiBinding.photoViewButton.visibility = View.INVISIBLE
            } else if (!state.isProcessing) {
                ui.refreshThumbnailVisibility()
            }

            val stageW = vfBinding.viewFinderStage.width.toFloat()
            val stageH = vfBinding.viewFinderStage.height.toFloat()
            if (stageW <= 0f || stageH <= 0f) return@post

            val gapWidth = (stageW * 0.12f).coerceAtLeast(60f)
            val scale = stageW / (stageW + gapWidth)
            val shift = (gapWidth * scale) / 2f

            if (edgeTopView.visibility != View.VISIBLE) edgeTopView.visibility = View.VISIBLE
            if (edgeBottomView.visibility != View.VISIBLE) edgeBottomView.visibility = View.VISIBLE

            vfBinding.viewFinder.scaleX = scale
            vfBinding.viewFinder.scaleY = scale

            val layout = settingsRepository.current().halfFrameLayout
            val isTopBottom = layout == PreferenceKeys.HALF_FRAME_LAYOUT_TB

            val baseShift = if (step == 0) -shift else shift
            val targetShift = if (isTopBottom) -baseShift else baseShift

            if (animate) {
                performHalfFrameAdvanceAnimation(targetShift, stageW, gapWidth * scale, isTopBottom, step)
            } else {
                state.isHalfFrameUiAnimating = false
                vfBinding.viewFinder.animate().cancel()
                vfBinding.viewFinder.translationX = targetShift
                vfBinding.viewFinder.alpha = 1f
                gapView.visibility = View.GONE
                snapshotView.visibility = View.GONE
            }

            if (vfBinding.viewFinder.translationY != 0f) {
                vfBinding.viewFinder.translationY = 0f
            }

            vfBinding.compositionOverlayView.scaleX = scale
            vfBinding.compositionOverlayView.scaleY = scale
            vfBinding.compositionOverlayView.translationX = targetShift
            vfBinding.compositionOverlayView.translationY = 0f
        }
    }

    private fun performHalfFrameAdvanceAnimation(
        targetShift: Float,
        stageW: Float,
        gapWidth: Float,
        isTopBottom: Boolean,
        step: Int
    ) {
        val vfBinding = ui.fragmentCameraBinding ?: return
        val vf = vfBinding.viewFinder
        val snapshot = vfBinding.halfFrameSnapshot
        val gap = vfBinding.halfFrameGapIndicator
        val state = env.runtimeState

        // Direction logic: SBS moves Left (-X), TB moves Right (+X)
        val moveFactor = if (isTopBottom) 1f else -1f
        val duration = 500L
        val interpolator = android.view.animation.AccelerateDecelerateInterpolator()

        // 1. Snapshot logic
        val bitmap = state.pendingVfSnapshot
        if (bitmap != null) {
            snapshot.setImageBitmap(bitmap)
            snapshot.visibility = View.VISIBLE
            snapshot.translationX = vf.translationX
            snapshot.scaleX = vf.scaleX
            snapshot.scaleY = vf.scaleY
            if (snapshot.layoutParams.width != vf.width || snapshot.layoutParams.height != vf.height) {
                snapshot.layoutParams.width = vf.width
                snapshot.layoutParams.height = vf.height
                snapshot.requestLayout()
            }
        }

        // 2. Gap logic (only show when moving FROM Shot 1 TO Shot 2)
        if (step == 1) {
            gap.visibility = View.VISIBLE
            val scaledVfWidth = vf.width * vf.scaleX
            gap.translationX = if (isTopBottom) {
                vf.translationX - gapWidth
            } else {
                vf.translationX + scaledVfWidth
            }
            val targetWidth = gapWidth.toInt()
            val targetHeight = (vf.height * vf.scaleY).toInt()
            if (gap.layoutParams.width != targetWidth || gap.layoutParams.height != targetHeight) {
                gap.layoutParams.width = targetWidth
                gap.layoutParams.height = targetHeight
                gap.requestLayout()
            }
        } else {
            gap.visibility = View.GONE
        }

        // 3. Prepare Live ViewFinder to slide in from opposite side
        vf.animate().cancel()
        state.isHalfFrameUiAnimating = true
        vf.translationX = targetShift - (moveFactor * stageW)

        // 4. Perform animations
        snapshot.animate()
            .translationX(snapshot.translationX + (moveFactor * stageW))
            .setDuration(duration)
            .setInterpolator(interpolator)
            .withEndAction {
                snapshot.visibility = View.GONE
                snapshot.setImageBitmap(null)
                state.pendingVfSnapshot = null
            }
            .start()

        if (gap.visibility == View.VISIBLE) {
            gap.animate()
                .translationX(gap.translationX + (moveFactor * stageW))
                .setDuration(duration)
                .setInterpolator(interpolator)
                .withEndAction { gap.visibility = View.GONE }
                .start()
        }

        vf.animate()
            .translationX(targetShift)
            .setDuration(duration)
            .setInterpolator(interpolator)
            .withEndAction { state.isHalfFrameUiAnimating = false }
            .start()

        animateFilmEdgeRoll(isTopBottom, duration)
    }

    private fun animateFilmEdgeRoll(isTopBottom: Boolean, duration: Long = 500L) {
        val vfBinding = ui.fragmentCameraBinding ?: return
        val topEdge = vfBinding.halfFrameFilmEdgeTop
        val bottomEdge = vfBinding.halfFrameFilmEdgeBottom

        topEdge.animate().cancel()
        bottomEdge.animate().cancel()

        val periodPx = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_DIP, 30f, env.hostContext.resources.displayMetrics
        )
        val rollDistance = periodPx * 10
        val moveFactor = if (isTopBottom) 1f else -1f
        val dist = moveFactor * rollDistance

        val interpolator = android.view.animation.AccelerateDecelerateInterpolator()

        topEdge.animate()
            .translationX(dist)
            .setDuration(duration)
            .setInterpolator(interpolator)
            .withEndAction { topEdge.translationX = 0f }
            .start()

        bottomEdge.animate()
            .translationX(dist)
            .setDuration(duration)
            .setInterpolator(interpolator)
            .withEndAction { bottomEdge.translationX = 0f }
            .start()
    }
}
