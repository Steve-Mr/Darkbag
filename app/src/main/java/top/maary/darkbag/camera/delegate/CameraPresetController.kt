package top.maary.darkbag.camera.delegate

import android.hardware.camera2.CameraCharacteristics
import android.view.View
import android.widget.Toast
import androidx.navigation.Navigation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.maary.darkbag.R
import top.maary.darkbag.fragments.CameraFragmentDirections
import top.maary.darkbag.models.BasicAdjustments
import top.maary.darkbag.models.ScenePreset
import top.maary.darkbag.models.ScenePresetCaptureConfig
import top.maary.darkbag.models.ScenePresetCategory
import top.maary.darkbag.preset.ScenePresetResolver
import top.maary.darkbag.repository.ScenePresetRepository
import top.maary.darkbag.repository.SettingsRepository
import top.maary.darkbag.ui.CameraBentoDeckView
import top.maary.darkbag.ui.ScenePresetBottomSheet
import top.maary.darkbag.utils.LensType
import java.util.UUID

/**
 * Coordinates Scene Preset (Cheat Sheet) lifecycle, top-left floating pill UI,
 * automatic recommended lens switching, GLSL tone preview synchronization,
 * and Layer 1 / Layer 2 manual override separation.
 */
class CameraPresetController(
    private val env: CameraEnvironmentHost,
    private val ui: CameraUiHost,
    private val coordinator: CameraCoordinatorHost,
    private val lensController: CameraLensController,
    private val compositionController: CameraCompositionController? = null
) {
    private val settingsRepository by lazy { SettingsRepository.getInstance(env.hostContext) }
    private val presetRepository by lazy { ScenePresetRepository.getInstance(env.hostContext) }
    private var tipHideJob: Job? = null

    fun initPresetBadge() {
        ui.cameraUiContainerBinding?.btnScenePresetBadge?.setOnClickListener {
            openPresetSheet()
        }
        ui.cameraUiContainerBinding?.btnScenePresetClear?.setOnClickListener {
            clearPreset()
        }
        restorePersistedPreset()
    }

    fun restorePersistedPreset() {
        val state = env.runtimeState
        state.presetApplyScope = presetRepository.getApplyScope()
        val persisted = presetRepository.getActivePreset()
        if (state.activeScenePreset?.id != persisted?.id) state.isPresetLutOverridden = false
        state.activeScenePreset = persisted
        syncGlslTonePreview()
        refreshBadgeState()
    }

    fun openPresetSheet() {
        val state = env.runtimeState
        ScenePresetBottomSheet.show(
            context = env.hostContext,
            presetRepository = presetRepository,
            activePresetId = state.activeScenePreset?.id,
            isDarkroomMode = false,
            onPresetSelected = { preset, explicitLensType ->
                applyPreset(preset, explicitLensType)
            },
            onPresetCleared = {
                clearPreset()
            },
            onSaveCurrentRequested = {
                saveCurrentAsCustomPreset()
            },
            onManagePresetsRequested = {
                val activity = env.hostActivity ?: return@show
                val navController = Navigation.findNavController(activity, R.id.fragment_container)
                if (navController.currentDestination?.id == R.id.camera_fragment) {
                    navController.navigate(CameraFragmentDirections.actionCameraToPresetManagement())
                }
            },
            onEditPresetRequested = { preset ->
                val activity = env.hostActivity ?: return@show
                val navController = Navigation.findNavController(activity, R.id.fragment_container)
                if (navController.currentDestination?.id == R.id.camera_fragment) {
                    navController.navigate(CameraFragmentDirections.actionCameraToPresetEditor(preset.id))
                }
            }
        )
    }

    fun applyPreset(preset: ScenePreset, explicitLensType: LensType? = null) {
        val state = env.runtimeState
        val scope = presetRepository.getApplyScope()
        state.presetApplyScope = scope

        // Clear Layer 2 overrides so the newly chosen preset starts clean
        state.currentEvIndex = 0
        state.isManualWb = false
        state.isPresetLutOverridden = false
        state.activeScenePreset = preset
        presetRepository.setActivePresetId(preset.id)

        // Multi-lens automatic switch (non-MultiCam back camera when applyLens is enabled)
        val isMultiCam = coordinator.activeCoordinator?.mode?.isMultiCamera == true
        if (scope.applyLens && !isMultiCam && state.lensFacing == CameraCharacteristics.LENS_FACING_BACK) {
            val preferred = if (explicitLensType != null) {
                listOf(explicitLensType) + preset.captureConfig.preferredLensTypes
            } else {
                preset.captureConfig.preferredLensTypes
            }
            val targetLens = ScenePresetResolver.resolveTargetLens(
                preferredTypes = preferred,
                availableLenses = state.availableLenses,
                facing = CameraCharacteristics.LENS_FACING_BACK
            )
            if (targetLens != null) {
                lensController.selectLensProgrammatically(targetLens)
            }
        }

        syncGlslTonePreview()
        coordinator.applyCameraControls()
        lensController.updateLensUI()
        ui.updateProInfoBar()
        if (state.activeManualTab != null) {
            ui.updateDialPanel()
        }
        refreshBadgeState()
        if (scope.applyComposition && !preset.compositionTemplateId.isNullOrBlank()) {
            compositionController?.applyTemplateFromPreset(preset.compositionTemplateId)
        }
        showTransientTip(preset.resolveTip(env.hostContext))
    }

    fun clearPreset() {
        val state = env.runtimeState
        val scope = state.presetApplyScope
        state.activeScenePreset = null
        state.isPresetLutOverridden = false
        presetRepository.setActivePresetId(null)

        syncGlslTonePreview()
        coordinator.applyCameraControls()
        lensController.updateLensUI()
        ui.updateProInfoBar()
        if (state.activeManualTab != null) {
            ui.updateDialPanel()
        }
        refreshBadgeState()
        if (scope.applyComposition) {
            compositionController?.clearTemplate(onlyIfFromPreset = true)
        }
        hideTipImmediately()
    }

    fun saveCurrentAsCustomPreset(): ScenePreset {
        val state = env.runtimeState
        val base = state.activeScenePreset
        val currentLensType = state.currentLens?.type ?: LensType.WIDE
        val effectiveEv = state.effectiveEvStops()
        val prefs = settingsRepository.current()
        val saveRaw = state.effectiveSaveRaw(
            prefs = prefs,
            hasExplicitSaveRawKey = settingsRepository.hasExplicitKey(top.maary.darkbag.repository.PreferenceKeys.SAVE_RAW)
        )
        val baseAdj = state.effectivePresetAdjustments() ?: BasicAdjustments()
        val mergedAdj = if (state.isManualWb) {
            baseAdj.copy(wbMode = 2, wbTempOffset = 0f, wbTintOffset = 0f, wbManualTempK = state.manualWbTempK.toFloat())
        } else {
            baseAdj
        }

        val customCount = presetRepository.getCustomPresets().size + 1
        val name = env.hostContext.getString(R.string.preset_custom_default_name, customCount)
        val custom = ScenePreset(
            id = "custom_${UUID.randomUUID().toString().take(8)}",
            isBuiltIn = false,
            customName = name,
            customTip = base?.resolveTip(env.hostContext)?.takeIf { it.isNotBlank() }
                ?: "${state.currentLens?.name ?: "1x"} · ${ScenePresetResolver.formatEvStops(effectiveEv)} EV",
            category = ScenePresetCategory.CUSTOM,
            captureConfig = ScenePresetCaptureConfig(
                preferredLensTypes = listOf(currentLensType),
                evStops = effectiveEv,
                saveRaw = saveRaw,
                hdrBurstCount = base?.captureConfig?.hdrBurstCount
            ),
            renderAdjustments = mergedAdj
        ).withColorLook(
            look = state.effectiveColorLook(prefs),
            fallbackStandardEngine = state.effectiveColorEngineMode(prefs.colorEngineMode)
        )

        presetRepository.saveCustomPreset(custom)
        applyPreset(custom)
        Toast.makeText(env.hostContext, R.string.preset_saved_toast, Toast.LENGTH_SHORT).show()
        return custom
    }

    fun syncGlslTonePreview() {
        env.sessionArbiter.lutProcessor?.setToneAdjustments(env.runtimeState.effectivePresetAdjustments())
        (coordinator as? top.maary.darkbag.camera.CameraControllerHub)?.lutController?.updateLiveLut()
    }

    fun refreshBadgeState() {
        val state = env.runtimeState
        val preset = state.activeScenePreset
        val isModified = state.hasPresetManualOverride
        val badge = ui.cameraUiContainerBinding?.btnScenePresetBadge
        val clearBtn = ui.cameraUiContainerBinding?.btnScenePresetClear

        if (preset == null) {
            env.cameraViewModel.updateScenePreset(null, null, null, false)
            badge?.let {
                it.text = env.hostContext.getString(R.string.preset_badge_off)
                CameraBentoDeckView.styleScenePresetBadge(it, isActive = false, isModified = false)
            }
            clearBtn?.visibility = View.GONE
            return
        }

        val name = preset.resolveName(env.hostContext)
        val evLabel = "${ScenePresetResolver.formatEvStops(state.effectiveEvStops())} EV"
        val dot = if (isModified) " •" else ""
        env.cameraViewModel.updateScenePreset(preset.id, name, evLabel, isModified)
        badge?.let {
            it.text = "$name · $evLabel$dot"
            CameraBentoDeckView.styleScenePresetBadge(it, isActive = true, isModified = isModified)
        }
        clearBtn?.let {
            it.visibility = View.VISIBLE
            CameraBentoDeckView.styleScenePresetClearButton(it)
        }
    }

    private fun showTransientTip(tip: String) {
        val toastView = ui.cameraUiContainerBinding?.tvPresetTipToast ?: return
        if (tip.isBlank()) {
            toastView.visibility = View.GONE
            return
        }
        tipHideJob?.cancel()
        toastView.text = tip
        toastView.alpha = 1f
        toastView.visibility = View.VISIBLE
        tipHideJob = env.lifecycleScope.launch(Dispatchers.Main) {
            delay(2500L)
            toastView.animate().alpha(0f).setDuration(250L).withEndAction {
                toastView.visibility = View.GONE
                toastView.alpha = 1f
            }.start()
        }
    }

    private fun hideTipImmediately() {
        tipHideJob?.cancel()
        ui.cameraUiContainerBinding?.tvPresetTipToast?.let {
            it.animate().cancel()
            it.visibility = View.GONE
            it.alpha = 1f
        }
    }
}
