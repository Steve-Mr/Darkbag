package top.maary.darkbag.camera

/**
 * Typed camera actions produced by hardware volume keys while on the viewfinder screen.
 */
sealed interface CameraVolumeKeyEvent {
    data object ShutterTap : CameraVolumeKeyEvent
    data object ShutterLongPressStart : CameraVolumeKeyEvent
    data object ShutterLongPressRelease : CameraVolumeKeyEvent
    data class Step(val delta: Int) : CameraVolumeKeyEvent
}
