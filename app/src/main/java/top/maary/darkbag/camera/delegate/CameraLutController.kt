package top.maary.darkbag.camera.delegate

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import android.view.View
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import top.maary.darkbag.R
import top.maary.darkbag.models.ColorLook
import top.maary.darkbag.models.toColorLook
import top.maary.darkbag.processor.ColorProcessor
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.repository.SettingsRepository
import top.maary.darkbag.ui.CameraBentoDeckView
import top.maary.darkbag.ui.ColorRecipeBottomSheet
import java.util.concurrent.atomic.AtomicLong

/** Coordinates color look selection, live OpenGL preview and flash / underexposure controls. */
class CameraLutController(
    private val env: CameraEnvironmentHost,
    private val ui: CameraUiHost,
    private val coordinator: CameraCoordinatorHost
) {
    private data class AppliedLutState(
        val processor: Any,
        val look: ColorLook,
        val previewEnabled: Boolean,
        val fallbackEngine: Int
    )

    private var activeLutJob: Job? = null
    private val lutRequestGen = AtomicLong(0L)
    @Volatile
    private var lastAppliedState: AppliedLutState? = null

    /** Connects the viewfinder TextureView to the LUT processor output and pushes the live LUT. */
    fun setupViewFinderBinding() {
        val proc = env.sessionArbiter.lutProcessor ?: return
        val vf = ui.fragmentCameraBinding?.viewFinder ?: return
        vf.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                proc.setOutputSurface(Surface(st), w, h)
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                proc.setOutputSurface(Surface(st), w, h)
            }
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                proc.setOutputSurface(null, 0, 0)
                return true
            }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
        if (vf.isAvailable) {
            vf.surfaceTexture?.let { st -> proc.setOutputSurface(Surface(st), vf.width, vf.height) }
        }
        updateLiveLut()
    }

    fun updateFlashIcon(btn: MaterialButton) {
        btn.text = null
        val flashOn = env.runtimeState.isFlashEnabled
        btn.setIconResource(if (flashOn) R.drawable.ic_flash_on else R.drawable.ic_flash_off)
        CameraBentoDeckView.styleBentoToggleTile(btn, flashOn, isTertiaryAccent = false)
    }

    fun updateUnderexposureButton() {
        val btn = ui.cameraUiContainerBinding?.flashButton ?: return
        val mode = SettingsRepository.getInstance(env.hostContext).current().hdrUnderexposureMode

        btn.text = null
        val iconRes = when {
            mode.contains("Dynamic") -> R.drawable.ic_hdr_dynamic
            mode == "Off" -> R.drawable.ic_exposure_off
            mode == "-1 EV" -> R.drawable.ic_exposure_neg_1
            mode == "-2 EV" -> R.drawable.ic_exposure_neg_2
            else -> R.drawable.ic_hdr_dynamic
        }
        btn.setIconResource(iconRes)
        CameraBentoDeckView.styleBentoToggleTile(btn, isActive = mode != "Off", isTertiaryAccent = false)
    }

    fun cycleUnderexposureMode() {
        val settingsRepository = SettingsRepository.getInstance(env.hostContext)
        val currentMode = settingsRepository.current().hdrUnderexposureMode
        val modes = PreferenceKeys.HDR_UNDEREXPOSURE_MODES
        val currentIndex = modes.indexOf(currentMode)
        val nextIndex = (currentIndex + 1) % modes.size
        val nextMode = modes[nextIndex]

        settingsRepository.setHdrUnderexposureMode(nextMode)
        updateUnderexposureButton()

        // Update lastHdrPlusConfig to reflect new mode immediately for the next shot
        env.runtimeState.lastHdrPlusConfig = null
    }

    fun updateLiveLut(colorLook: ColorLook? = null) {
        val snapshot = SettingsRepository.getInstance(env.hostContext).current()
        val effectiveLook = env.runtimeState.effectiveColorLook(colorLook ?: snapshot.toColorLook())
        val fallbackEngine = env.runtimeState.effectiveColorEngineMode(snapshot.colorEngineMode)
        if (env.cameraViewModel.uiState.value.activeColorLook != effectiveLook) {
            env.cameraViewModel.updateColorLook(effectiveLook)
        }
        ui.cameraUiContainerBinding?.let {
            CameraBentoDeckView.bindRecipeRow(it, effectiveLook)
        }

        val proc = env.sessionArbiter.lutProcessor ?: return
        val targetState = AppliedLutState(proc, effectiveLook, snapshot.enableLutPreview, fallbackEngine)
        if (lastAppliedState == targetState && activeLutJob?.isActive != true) {
            return
        }
        activeLutJob?.cancel()
        lastAppliedState = null
        val requestGen = lutRequestGen.incrementAndGet()
        activeLutJob = env.lifecycleScope.launch(Dispatchers.IO) {
            var lutData: FloatArray? = null
            var size = 0
            var tonePostLut = false
            var effectiveLogIndex = 0
            val engineMode: Int
            if (effectiveLook is ColorLook.ModernFilm) {
                engineMode = ColorProcessor.COLOR_ENGINE_C41_FILM
                if (snapshot.enableLutPreview) {
                    lutData = ColorProcessor.bakeFilmPreviewLutCached(env.hostContext, effectiveLook.recipe)
                    if (lutData != null) {
                        size = 33
                        effectiveLogIndex = 3 // Fujifilm F-Log2 Rec.2020
                        tonePostLut = true
                    }
                }
            } else {
                val params = effectiveLook.toNativeParams(env.hostContext, env.lutManager, fallbackEngine)
                engineMode = params.colorEngineMode
                if (snapshot.enableLutPreview) {
                    effectiveLogIndex = params.targetLogIndex
                    lutData = params.lutPath?.let { ColorProcessor.loadLutData(it) }
                    if (lutData != null) {
                        size = Math.round(Math.cbrt((lutData.size / 3).toDouble())).toInt()
                    }
                }
            }
            if (isActive && lutRequestGen.get() == requestGen) {
                proc.updateColorEngineMode(engineMode)
                proc.updateLut(lutData, size, effectiveLogIndex, tonePostLut)
                lastAppliedState = targetState
            }
        }
    }

    fun showLutMenu() {
        ColorRecipeBottomSheet.show(
            context = env.hostContext,
            lutManager = env.lutManager,
            initialLook = env.cameraViewModel.uiState.value.activeColorLook,
            onLookSelected = { look ->
                if (env.runtimeState.activeScenePreset != null) {
                    env.runtimeState.isPresetLutOverridden = true
                    (coordinator as? top.maary.darkbag.camera.CameraControllerHub)?.presetController?.refreshBadgeState()
                }
                updateLiveLut(look)
            }
        )
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    fun bindRecipeControls() {
        val uiBinding = ui.cameraUiContainerBinding ?: return
        val lookCard = uiBinding.lutSwitcherButton
        val openColorRecipeSheet = View.OnClickListener {
            ui.dismissFloatingOverlays()
            showLutMenu()
        }
        lookCard.setOnClickListener(openColorRecipeSheet)

        // Horizontal swipe quick-cycle across Everyday + Modern Film stocks
        val density = env.hostContext.resources.displayMetrics.density
        val swipeThresholdPx = 28f * density
        var downX = 0f
        var downY = 0f
        var swiped = false
        lookCard.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    swiped = false
                    false
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (!swiped && kotlin.math.abs(dx) > swipeThresholdPx && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.3f) {
                        swiped = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        val direction = if (dx < 0f) 1 else -1
                        cycleQuickLook(direction)
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    }
                    swiped
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    val handled = swiped
                    if (handled) v.isPressed = false
                    swiped = false
                    handled
                }
                else -> false
            }
        }
        updateLiveLut()
        CameraBentoDeckView.applyDynamicRowHeights(uiBinding)
    }

    fun cycleQuickLook(direction: Int) {
        val quickLooks: List<ColorLook> = listOf(ColorLook.Everyday) +
            top.maary.darkbag.models.FilmStock.entries.map {
                ColorLook.ModernFilm(top.maary.darkbag.models.FilmRecipe(stock = it))
            }
        if (quickLooks.isEmpty()) return
        val current = env.cameraViewModel.uiState.value.activeColorLook
        val currentIdx = quickLooks.indexOfFirst { it == current }.let { if (it < 0) 0 else it }
        val step = if (direction >= 0) 1 else -1
        val nextIdx = (currentIdx + step + quickLooks.size) % quickLooks.size
        val nextLook = quickLooks[nextIdx]
        SettingsRepository.getInstance(env.hostContext).setColorLook(nextLook)
        if (env.runtimeState.activeScenePreset != null) {
            env.runtimeState.isPresetLutOverridden = true
            (coordinator as? top.maary.darkbag.camera.CameraControllerHub)?.presetController?.refreshBadgeState()
        }
        updateLiveLut(nextLook)
    }

    fun onDestroy() {
        lutRequestGen.incrementAndGet()
        activeLutJob?.cancel()
        activeLutJob = null
        lastAppliedState = null
    }
}
