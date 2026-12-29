package top.maary.darkbag.camera.delegate

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.View
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.maary.darkbag.R
import top.maary.darkbag.composition.CompositionAngleMonitor
import top.maary.darkbag.composition.CompositionOrientationResolver
import top.maary.darkbag.composition.ReferenceGuideProcessor
import top.maary.darkbag.models.CompositionCategory
import top.maary.darkbag.models.CompositionOrientationPolicy
import top.maary.darkbag.models.CompositionOverlayMode
import top.maary.darkbag.models.CompositionTemplate
import top.maary.darkbag.repository.CompositionTemplateRepository
import top.maary.darkbag.ui.CameraBentoDeckView
import top.maary.darkbag.ui.CompositionTemplateBottomSheet
import java.io.File
import java.util.UUID

/**
 * Coordinates Composition Template lifecycle, viewfinder overlay rendering, live IMU pitch/roll
 * angle guidance, reference-image import/edge-trace loading, and interactive Adjust Mode.
 */
class CameraCompositionController(
    private val env: CameraEnvironmentHost,
    private val ui: CameraUiHost
) {
    private val repository by lazy { CompositionTemplateRepository.getInstance(env.hostContext) }
    private var tipHideJob: Job? = null
    private var bitmapLoadJob: Job? = null
    private var importJob: Job? = null
    private var isStarted: Boolean = false
    private var currentRefBitmap: Bitmap? = null
    private var currentDeviceOrientationDegrees: Int = 0
    private var lastResolvedRotation: Int = 0
    private var currentImuSurfaceRotation: Int = android.view.Surface.ROTATION_0

    private var savedScaleBeforeAdjust: Float = 1.0f
    private var savedOffsetXBeforeAdjust: Float = 0f
    private var savedOffsetYBeforeAdjust: Float = 0f

    private val angleMonitor by lazy {
        CompositionAngleMonitor(
            context = env.hostContext,
            displayRotationProvider = { currentImuSurfaceRotation },
            onSample = { sample ->
                ui.fragmentCameraBinding?.compositionOverlayView?.tiltSample = sample
            }
        )
    }

    val isAdjustMode: Boolean
        get() = env.runtimeState.isCompositionAdjustMode

    fun initCompositionBadge() {
        val binding = ui.cameraUiContainerBinding ?: return
        binding.btnCompositionBadge.setOnClickListener { openCompositionSheet() }
        binding.btnCompositionMirror.setOnClickListener { toggleMirror() }
        binding.btnCompositionClear.setOnClickListener { clearTemplate(onlyIfFromPreset = false) }
        binding.btnCompositionAdjustReset.setOnClickListener {
            ui.fragmentCameraBinding?.compositionOverlayView?.resetReferenceTransform()
        }
        binding.btnCompositionAdjustDone.setOnClickListener {
            exitAdjustMode(save = true)
        }
        restorePersistedTemplate()
    }

    fun restorePersistedTemplate() {
        val state = env.runtimeState
        state.compositionOpacity = repository.getOverlayOpacity()
        state.isCompositionMirrored = repository.isMirrored()
        val persisted = repository.getActiveTemplate()
        state.activeCompositionTemplate = persisted
        syncOverlayView()
        refreshBadgeState()
        updateAngleMonitorState()
    }

    fun onStart() {
        isStarted = true
        updateAngleMonitorState()
    }

    fun onStop() {
        isStarted = false
        angleMonitor.stop()
    }

    fun onDestroy() {
        isStarted = false
        angleMonitor.stop()
        tipHideJob?.cancel()
        bitmapLoadJob?.cancel()
        importJob?.cancel()
        ui.fragmentCameraBinding?.compositionOverlayView?.referenceBitmap = null
        currentRefBitmap?.let { if (!it.isRecycled) it.recycle() }
        currentRefBitmap = null
    }

    fun openCompositionSheet() {
        val state = env.runtimeState
        CompositionTemplateBottomSheet.show(
            context = env.hostContext,
            repository = repository,
            activeTemplateId = state.activeCompositionTemplate?.id,
            initialOpacity = state.compositionOpacity,
            initialMirrored = state.isCompositionMirrored,
            onTemplateSelected = { tpl ->
                applyTemplate(tpl, fromPreset = false)
            },
            onTemplateCleared = {
                clearTemplate(onlyIfFromPreset = false)
            },
            onOpacityChanged = { opacity ->
                state.compositionOpacity = opacity.coerceIn(0.15f, 0.90f)
                repository.setOverlayOpacity(state.compositionOpacity)
                ui.fragmentCameraBinding?.compositionOverlayView?.overlayOpacity = state.compositionOpacity
            },
            onMirrorToggled = { mirrored ->
                state.isCompositionMirrored = mirrored
                repository.setMirrored(mirrored)
                ui.fragmentCameraBinding?.compositionOverlayView?.isMirrored = mirrored
                refreshBadgeState()
            },
            onToggleEdgeTrace = { tpl, edgeEnabled ->
                val cfg = tpl.referenceConfig ?: return@show
                val updatedCfg = cfg.copy(edgeTraceEnabled = edgeEnabled)
                val updated = tpl.copy(referenceConfig = updatedCfg)
                if (state.activeCompositionTemplate?.id == updated.id) {
                    state.activeCompositionTemplate = updated
                    loadReferenceBitmapAsync(updated)
                }
                env.lifecycleScope.launch(Dispatchers.IO) {
                    repository.updateReferenceConfig(tpl.id, updatedCfg)
                }
            },
            onAdjustReferenceRequested = { tpl ->
                if (state.activeCompositionTemplate?.id != tpl.id) {
                    applyTemplate(tpl, fromPreset = false)
                }
                enterAdjustMode()
            },
            onImportReferenceRequested = {
                env.launchCompositionReferencePicker()
            },
            onTemplateDeleted = { deletedId ->
                if (state.activeCompositionTemplate?.id == deletedId) {
                    clearTemplate(onlyIfFromPreset = false)
                }
                env.lifecycleScope.launch(Dispatchers.IO) {
                    repository.deleteCustomTemplate(deletedId)
                }
            }
        )
    }

    fun applyTemplate(template: CompositionTemplate, fromPreset: Boolean = false) {
        val state = env.runtimeState
        if (state.isCompositionAdjustMode) {
            exitAdjustMode(save = false)
        }
        state.activeCompositionTemplate = template
        state.isCompositionFromPreset = fromPreset
        repository.setActiveTemplateId(template.id)
        syncOverlayView()
        refreshBadgeState()
        updateAngleMonitorState()
        showTransientTip(template.resolveTip(env.hostContext))
    }

    fun applyTemplateFromPreset(templateId: String?) {
        if (templateId.isNullOrBlank()) return
        val tpl = repository.getTemplateById(templateId) ?: return
        applyTemplate(tpl, fromPreset = true)
    }

    fun clearTemplate(onlyIfFromPreset: Boolean = false) {
        val state = env.runtimeState
        if (onlyIfFromPreset && !state.isCompositionFromPreset) return
        if (state.isCompositionAdjustMode) {
            exitAdjustMode(save = false)
        }
        bitmapLoadJob?.cancel()
        state.activeCompositionTemplate = null
        state.isCompositionFromPreset = false
        repository.setActiveTemplateId(null)
        syncOverlayView()
        refreshBadgeState()
        updateAngleMonitorState()
        hideTipImmediately()
    }

    fun toggleMirror() {
        val state = env.runtimeState
        val tpl = state.activeCompositionTemplate ?: return
        if (!tpl.supportsMirror) return
        state.isCompositionMirrored = !state.isCompositionMirrored
        repository.setMirrored(state.isCompositionMirrored)
        ui.fragmentCameraBinding?.compositionOverlayView?.isMirrored = state.isCompositionMirrored
        refreshBadgeState()
    }

    fun onDeviceOrientationChanged(degrees: Int, animate: Boolean = true) {
        currentDeviceOrientationDegrees = CompositionOrientationResolver.normalizeDegrees(degrees)
        updateOrientationState(animate = animate)
    }

    private fun updateOrientationState(animate: Boolean) {
        val tpl = env.runtimeState.activeCompositionTemplate
        val refAspect = currentRefBitmap
            ?.takeIf { !it.isRecycled && it.height > 0 }
            ?.let { it.width.toFloat() / it.height.toFloat() }
            ?: tpl?.referenceConfig?.aspectRatio
        val policy = tpl?.orientationPolicy ?: CompositionOrientationPolicy.AUTO_ROTATE
        val resolution = CompositionOrientationResolver.resolve(
            policy = policy,
            deviceOrientationDegrees = currentDeviceOrientationDegrees,
            lastResolvedRotation = lastResolvedRotation,
            referenceAspectRatio = refAspect
        )
        lastResolvedRotation = resolution.overlayRotationDegrees
        currentImuSurfaceRotation = resolution.imuSurfaceRotation
        ui.fragmentCameraBinding?.compositionOverlayView?.setOrientationState(
            deviceOrientationDegrees = currentDeviceOrientationDegrees,
            resolution = resolution,
            animate = animate
        )
    }

    fun handlePickedReferenceUri(uri: Uri) {
        importJob?.cancel()
        importJob = env.lifecycleScope.launch(Dispatchers.Main) {
            val templateId = "ref_${UUID.randomUUID().toString().take(8)}"
            val refConfig = withContext(Dispatchers.Default) {
                ReferenceGuideProcessor.importFromUri(env.hostContext, uri, templateId)
            }
            if (refConfig == null) {
                Toast.makeText(env.hostContext, R.string.composition_import_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val template = withContext(Dispatchers.IO) {
                val count = repository.getCustomTemplates().size + 1
                val name = env.hostContext.getString(R.string.composition_reference_default_name, count)
                val created = CompositionTemplate(
                    id = templateId,
                    isBuiltIn = false,
                    customName = name,
                    customTip = env.hostContext.getString(R.string.composition_tip_reference_default),
                    category = CompositionCategory.REFERENCE,
                    overlayMode = CompositionOverlayMode.REFERENCE_IMAGE,
                    referenceConfig = refConfig,
                    orientationPolicy = CompositionOrientationPolicy.MATCH_REFERENCE_ASPECT
                )
                repository.saveCustomTemplate(created)
                created
            }
            applyTemplate(template, fromPreset = false)
            Toast.makeText(env.hostContext, R.string.composition_import_success, Toast.LENGTH_SHORT).show()
        }
    }

    fun enterAdjustMode() {
        val state = env.runtimeState
        val tpl = state.activeCompositionTemplate ?: return
        if (tpl.overlayMode != CompositionOverlayMode.REFERENCE_IMAGE) return
        val cfg = tpl.referenceConfig ?: return
        savedScaleBeforeAdjust = cfg.scale
        savedOffsetXBeforeAdjust = cfg.offsetX
        savedOffsetYBeforeAdjust = cfg.offsetY
        state.isCompositionAdjustMode = true

        ui.fragmentCameraBinding?.compositionOverlayView?.isAdjustMode = true
        ui.cameraUiContainerBinding?.compositionAdjustBar?.visibility = View.VISIBLE
        ui.notifyFloatingOverlayStateChanged()
    }

    fun exitAdjustMode(save: Boolean) {
        val state = env.runtimeState
        val overlay = ui.fragmentCameraBinding?.compositionOverlayView
        val tpl = state.activeCompositionTemplate
        if (state.isCompositionAdjustMode && tpl != null && tpl.overlayMode == CompositionOverlayMode.REFERENCE_IMAGE) {
            val cfg = tpl.referenceConfig
            if (cfg != null) {
                if (save && overlay != null) {
                    val updatedCfg = cfg.copy(
                        scale = overlay.refScale,
                        offsetX = overlay.refOffsetX,
                        offsetY = overlay.refOffsetY
                    )
                    val updated = tpl.copy(referenceConfig = updatedCfg)
                    state.activeCompositionTemplate = updated
                    env.lifecycleScope.launch(Dispatchers.IO) {
                        repository.updateReferenceConfig(tpl.id, updatedCfg)
                    }
                } else if (overlay != null) {
                    overlay.refScale = savedScaleBeforeAdjust
                    overlay.refOffsetX = savedOffsetXBeforeAdjust
                    overlay.refOffsetY = savedOffsetYBeforeAdjust
                }
            }
        }
        state.isCompositionAdjustMode = false
        overlay?.isAdjustMode = false
        ui.cameraUiContainerBinding?.compositionAdjustBar?.visibility = View.GONE
        ui.notifyFloatingOverlayStateChanged()
    }

    private fun syncOverlayView() {
        val overlay = ui.fragmentCameraBinding?.compositionOverlayView ?: return
        val state = env.runtimeState
        val tpl = state.activeCompositionTemplate
        overlay.overlayOpacity = state.compositionOpacity
        overlay.isMirrored = state.isCompositionMirrored
        overlay.template = tpl
        if (tpl?.overlayMode == CompositionOverlayMode.REFERENCE_IMAGE) {
            bitmapLoadJob?.cancel()
            overlay.referenceBitmap = null
            currentRefBitmap?.let { if (!it.isRecycled) it.recycle() }
            currentRefBitmap = null
            updateOrientationState(animate = false)
            tpl.referenceConfig?.let { cfg ->
                overlay.refScale = cfg.scale
                overlay.refOffsetX = cfg.offsetX
                overlay.refOffsetY = cfg.offsetY
            }
            loadReferenceBitmapAsync(tpl)
        } else {
            bitmapLoadJob?.cancel()
            overlay.referenceBitmap = null
            currentRefBitmap?.let { if (!it.isRecycled) it.recycle() }
            currentRefBitmap = null
            updateOrientationState(animate = false)
        }
    }

    private fun loadReferenceBitmapAsync(template: CompositionTemplate) {
        val cfg = template.referenceConfig ?: return
        val path = if (cfg.edgeTraceEnabled && !cfg.edgeTracePath.isNullOrBlank()) {
            cfg.edgeTracePath
        } else {
            cfg.imagePath
        }
        bitmapLoadJob?.cancel()
        bitmapLoadJob = env.lifecycleScope.launch(Dispatchers.Main) {
            val bitmap = withContext(Dispatchers.IO) {
                val file = File(path)
                if (!file.exists()) return@withContext null
                runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
            }
            if (env.runtimeState.activeCompositionTemplate?.id != template.id) {
                bitmap?.recycle()
                return@launch
            }
            val old = currentRefBitmap
            currentRefBitmap = bitmap
            ui.fragmentCameraBinding?.compositionOverlayView?.referenceBitmap = bitmap
            updateOrientationState(animate = false)
            if (old != null && old !== bitmap && !old.isRecycled) {
                old.recycle()
            }
        }
    }

    private fun updateAngleMonitorState() {
        val needsAngles = env.runtimeState.activeCompositionTemplate?.angleGuidance != null
        if (isStarted && needsAngles) {
            angleMonitor.start()
        } else {
            angleMonitor.stop()
            ui.fragmentCameraBinding?.compositionOverlayView?.tiltSample = null
        }
    }

    fun refreshBadgeState() {
        val state = env.runtimeState
        val tpl = state.activeCompositionTemplate
        val badge = ui.cameraUiContainerBinding?.btnCompositionBadge
        val mirrorBtn = ui.cameraUiContainerBinding?.btnCompositionMirror
        val clearBtn = ui.cameraUiContainerBinding?.btnCompositionClear

        if (tpl == null) {
            env.cameraViewModel.updateCompositionTemplate(null, null)
            badge?.let {
                it.text = env.hostContext.getString(R.string.composition_badge_off)
                CameraBentoDeckView.styleScenePresetBadge(it, isActive = false, isModified = false)
            }
            mirrorBtn?.visibility = View.GONE
            clearBtn?.visibility = View.GONE
            return
        }

        val name = tpl.resolveName(env.hostContext)
        env.cameraViewModel.updateCompositionTemplate(tpl.id, name)
        badge?.let {
            it.text = name
            CameraBentoDeckView.styleScenePresetBadge(it, isActive = true, isModified = false)
        }
        mirrorBtn?.let {
            it.visibility = if (tpl.supportsMirror) View.VISIBLE else View.GONE
            CameraBentoDeckView.styleScenePresetBadge(it, isActive = state.isCompositionMirrored, isModified = false)
        }
        clearBtn?.let {
            it.visibility = View.VISIBLE
            CameraBentoDeckView.styleScenePresetClearButton(it)
        }
    }

    private fun showTransientTip(tip: String) {
        val toastView = ui.cameraUiContainerBinding?.tvCompositionTipToast ?: return
        if (tip.isBlank()) {
            toastView.visibility = View.GONE
            return
        }
        tipHideJob?.cancel()
        toastView.text = tip
        toastView.alpha = 1f
        toastView.visibility = View.VISIBLE
        toastView.setOnClickListener { hideTipImmediately() }
        tipHideJob = env.lifecycleScope.launch(Dispatchers.Main) {
            delay(3200L)
            toastView.animate().alpha(0f).setDuration(250L).withEndAction {
                toastView.visibility = View.GONE
                toastView.alpha = 1f
            }.start()
        }
    }

    private fun hideTipImmediately() {
        tipHideJob?.cancel()
        ui.cameraUiContainerBinding?.tvCompositionTipToast?.let {
            it.animate().cancel()
            it.visibility = View.GONE
            it.alpha = 1f
        }
    }
}
