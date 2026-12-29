package top.maary.darkbag.camera.delegate

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.OrientationEventListener
import androidx.core.content.ContextCompat
import top.maary.darkbag.camera.video.CameraVideoController
import top.maary.darkbag.models.StandardTimingTracker
import top.maary.darkbag.repository.SettingsRepository

/**
 * Owns the shutter button: tap dispatch to the active coordinator (no mode branches), long-press
 * video recording, burst/processing visuals, and orientation-driven dot rotation.
 */
class CameraShutterController(
    private val env: CameraEnvironmentHost,
    private val ui: CameraUiHost,
    private val coordinator: CameraCoordinatorHost,
    private val overlayController: CameraOverlayController,
    private val focusMeteringController: CameraFocusMeteringController,
    private val videoController: CameraVideoController
) {
    var onDeviceOrientationChanged: ((Int) -> Unit)? = null

    private val orientationListener by lazy {
        object : OrientationEventListener(env.hostContext) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                val degrees = when (orientation) {
                    in 45 until 135 -> 90
                    in 135 until 225 -> 180
                    in 225 until 315 -> 270
                    else -> 0
                }
                if (degrees != env.runtimeState.deviceOrientationDegrees) {
                    env.runtimeState.deviceOrientationDegrees = degrees
                    updateShutterOrientation()
                    onDeviceOrientationChanged?.invoke(degrees)
                }
            }
        }
    }

    fun enableOrientationTracking() = orientationListener.enable()

    fun disableOrientationTracking() = orientationListener.disable()

    fun onDestroy() {
        disableOrientationTracking()
    }

    /** Wires tap + long-press handling. */
    fun bindShutter() {
        val shutter = ui.cameraUiContainerBinding?.cameraCaptureButton ?: return
        shutter.isLongPressHoldEnabled = true
        shutter.onLongPressHoldStarted = {
            if (coordinator.activeCoordinator?.onShutterLongPressed() != true &&
                !env.runtimeState.isBurstActive && coordinator.activeCoordinator?.supportsLongPressVideo() == true
            ) {
                startLongPressRecording()
            }
        }
        shutter.onLongPressHoldReleased = { videoController.handleShutterLongPressReleased() }
        shutter.setOnClickListener {
            val timing = StandardTimingTracker(
                shutterClick = System.currentTimeMillis(),
                shutterPressElapsedNs = SystemClock.elapsedRealtimeNanos()
            )
            coordinator.ensureActiveCoordinator()?.onShutterTriggered(timing)
        }
    }

    private fun startLongPressRecording() {
        val action = SettingsRepository.getInstance(env.hostContext).current().shutterLongPressAction
        val hasAudio = ContextCompat.checkSelfPermission(env.hostContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        videoController.handleShutterLongPress(
            action = action,
            isAudioGranted = hasAudio,
            shouldShowRationale = env.shouldShowAudioPermissionRationale(),
            onShowRationale = { onContinueSilent ->
                videoController.showAudioPermissionRationaleDialog(
                    onRequestPermission = { env.requestAudioPermission() },
                    onContinueSilent = onContinueSilent
                )
            },
            onLaunchPermissionRequest = { env.requestAudioPermission() }
        )
    }

    fun triggerVolumeShutterTap() {
        if (env.runtimeState.isBurstActive || videoController.isRecording) return
        val button = ui.cameraUiContainerBinding?.cameraCaptureButton ?: return
        if (!button.isEnabled) return
        button.simulateClick()
    }

    fun triggerVolumeShutterLongPressStart() {
        if (coordinator.activeCoordinator?.onShutterLongPressed() == true) return
        if (env.runtimeState.isBurstActive || videoController.isRecording) return
        if (coordinator.activeCoordinator?.supportsLongPressVideo() != true) return
        ui.cameraUiContainerBinding?.cameraCaptureButton?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        startLongPressRecording()
    }

    fun triggerVolumeShutterLongPressRelease() {
        videoController.handleShutterLongPressReleased()
        if (!videoController.isRecording) {
            ui.cameraUiContainerBinding?.cameraCaptureButton?.setRecordingState(false)
        }
    }

    /** Quick ZSL confirmation: haptic plus a short scale pulse, without a capture blackout. */
    fun showZslCaptureFeedback() {
        val button = ui.cameraUiContainerBinding?.cameraCaptureButton ?: return
        button.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        button.animate().cancel()
        button.animate()
            .scaleX(0.94f)
            .scaleY(0.94f)
            .setDuration(70L)
            .withEndAction {
                button.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(90L)
                    .start()
            }
            .start()
    }

    /** Locks the shutter and starts blackout / processing visuals for an accepted capture. */
    fun showShutterVisuals() {
        env.runtimeState.isBurstActive = true
        env.cameraViewModel.setBurstActive(true)
        ui.cameraUiContainerBinding?.cameraCaptureButton?.apply {
            setProgress(0f)
            startRotation()
            isEnabled = false
        }
        overlayController.showShutterBlackout()
        overlayController.showProcessingAnimation()
    }

    /** Restores the shutter after a capture finished and releases the focus/metering lock. */
    fun resetBurstUi() {
        ui.cameraUiContainerBinding?.cameraCaptureButton?.apply {
            setProgress(0f)
            stopRotation()
            isEnabled = true
        }
        env.runtimeState.isBurstActive = false
        focusMeteringController.unlockFocusAndMetering()
    }

    fun updateShutterOrientation() {
        env.cameraViewModel.setShutterDotRotation(getDotTargetRotation())
    }

    fun getDotTargetRotation(): Float =
        coordinator.activeCoordinator?.getShutterDotRotation(env.runtimeState.deviceOrientationDegrees)
            ?: -env.runtimeState.deviceOrientationDegrees.toFloat()
}
